package dev.candela.world;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.IntStream;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * A grid of 64 or 128 blocks along each side, around the camera, that light is spread through. Stored in 2D textures.
 * Addressing wraps, so blocks keep their texel as the camera moves and nothing has to be copied.
 * Each 16x16x16 section is one 64x64 tile. Keep in sync with light_volume.glsl.
 */
public final class LightVolume {
	public static final int EMITTER_FLOATS = 8;
	private static final int TILE = 64;
	private static final int UPLOADS_PER_FRAME = 6;
	private static final Vector3f WARM = new Vector3f(1.0F, 0.68F, 0.38F);

	/** Blocks along each side, 64 or 128. */
	public final int size;
	private final int bits;
	private final int sections;
	private final int tilesWide;
	private final GpuTexture blocks;
	private final GpuTextureView blocksView;
	private final GpuTexture[] light = new GpuTexture[2];
	private final GpuTextureView[] lightViews = new GpuTextureView[2];
	private final ByteBuffer uploadTile = MemoryUtil.memAlloc(TILE * TILE * 4);
	private final FloatArrayList sectionEmitters = new FloatArrayList();
	private final long[] slots;
	private final boolean[] valid;
	/** Slots whose tile holds a section's blocks, whether or not it is up to date. */
	private final boolean[] filled;
	private final float[] @Nullable [] emitters;
	private float[] bestScore = new float[0];
	/** Section offsets, nearest to the middle first. */
	private final int[] order;
	private int current;
	/** Sections sent by the last update. */
	private int uploaded;
	private BlockPos origin = BlockPos.ZERO;
	private ClientLevel level;

	public LightVolume(int size) {
		this.size = size;
		this.sections = size / 16;
		this.bits = Integer.numberOfTrailingZeros(this.sections);
		this.tilesWide = size == 64 ? 8 : 32;
		int count = this.sections * this.sections * this.sections;
		this.slots = new long[count];
		this.valid = new boolean[count];
		this.filled = new boolean[count];
		this.emitters = new float[count][];
		float middle = (this.sections - 1) / 2.0F;
		this.order = IntStream.range(0, count).boxed().sorted(Comparator.comparingDouble(i ->
				Mth.square((i & this.sections - 1) - middle) + Mth.square((i >> this.bits & this.sections - 1) - middle) + Mth.square((i >> 2 * this.bits) - middle)))
			.mapToInt(Integer::intValue).toArray();
		this.blocks = this.texture("blocks", GpuFormat.RGBA8_UNORM);
		this.blocksView = RenderSystem.getDevice().createTextureView(this.blocks);
		for (int i = 0; i < 2; i++) {
			this.light[i] = this.texture("light " + i, GpuFormat.RGBA16_FLOAT);
			this.lightViews[i] = RenderSystem.getDevice().createTextureView(this.light[i]);
		}
		this.reset();
	}

	public void close() {
		MemoryUtil.memFree(this.uploadTile);
		this.blocksView.close();
		this.blocks.close();
		for (int i = 0; i < 2; i++) {
			this.lightViews[i].close();
			this.light[i].close();
		}
	}

	private GpuTexture texture(String name, GpuFormat format) {
		return RenderSystem.getDevice().createTexture("Candela " + name,
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, format, this.tilesWide * TILE, this.slots.length / this.tilesWide * TILE, 1, 1);
	}

	/** Whether the volume has caught up (nothing sent last update) and holds the section at {@code pos}. */
	public boolean holds(BlockPos pos) {
		int slot = this.slot(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
		return this.uploaded == 0 && this.valid[slot] && this.slots[slot] == SectionPos.asLong(pos);
	}

	public BlockPos origin() {
		return this.origin;
	}

	public GpuTextureView blocks() {
		return this.blocksView;
	}

	public GpuTextureView light() {
		return this.lightViews[this.current];
	}

	public GpuTextureView nextLight() {
		return this.lightViews[1 - this.current];
	}

	public void swap() {
		this.current = 1 - this.current;
	}

	private void reset() {
		Arrays.fill(this.valid, false);
		Arrays.fill(this.filled, false);
		Arrays.fill(this.emitters, null);
		Vector3f black = new Vector3f();
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		org.joml.Vector4f clear = new org.joml.Vector4f(black, 0.0F);
		encoder.clearColorTexture(this.blocks, clear);
		encoder.clearColorTexture(this.light[0], clear);
		encoder.clearColorTexture(this.light[1], clear);
	}

	public void blockChanged(BlockPos pos, BlockState before, BlockState after) {
		if (before.getLightEmission() == after.getLightEmission() && before.getBlock() == after.getBlock()
			|| !affectsLight(before) && !affectsLight(after)) {
			return;
		}
		int slot = this.slot(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
		if (this.slots[slot] == SectionPos.asLong(pos)) {
			this.valid[slot] = false;
		}
	}

	public void markColumnDirty(int chunkX, int chunkZ) {
		for (int i = 0; i < this.slots.length; i++) {
			if (SectionPos.x(this.slots[i]) == chunkX && SectionPos.z(this.slots[i]) == chunkZ) {
				this.valid[i] = false;
			}
		}
	}

	public void update(ClientLevel level, Vec3 camera) {
		if (this.level != level) {
			this.level = level;
			this.reset();
		}
		// Round to the nearest section boundary so the camera always has at least 24 blocks on every side.
		int baseX = Math.floorDiv((int) Math.floor(camera.x) + 8, 16) - this.sections / 2;
		int baseY = Math.floorDiv((int) Math.floor(camera.y) + 8, 16) - this.sections / 2;
		int baseZ = Math.floorDiv((int) Math.floor(camera.z) + 8, 16) - this.sections / 2;
		this.origin = new BlockPos(baseX << 4, baseY << 4, baseZ << 4);

		int validCount = 0;
		for (boolean ok : this.valid) {
			if (ok) {
				validCount++;
			}
		}
		int maxUploads = validCount < this.slots.length / 2 ? UPLOADS_PER_FRAME : 2;
		long deadline = System.nanoTime() + 350_000L;
		int uploads = 0;
		this.uploaded = 0;
		for (int i = 0; i < this.slots.length && uploads < maxUploads; i++) {
			int offset = this.order[i];
			int x = baseX + (offset & this.sections - 1);
			int y = baseY + (offset >> this.bits & this.sections - 1);
			int z = baseZ + (offset >> 2 * this.bits);
			int slot = this.slot(x, y, z);
			long key = SectionPos.asLong(x, y, z);
			if (this.valid[slot] && this.slots[slot] == key) {
				continue;
			}
			LevelChunk chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
			if (chunk != null) {
				this.upload(level, chunk, x, y, z, slot);
				this.slots[slot] = key;
				this.valid[slot] = true;
				this.filled[slot] = true;
				uploads++;
				this.uploaded++;
				if (System.nanoTime() >= deadline) break;
			} else if (this.filled[slot] && this.slots[slot] != key) {
				// The slot still shows the section that left the volume.
				this.clearTile(slot);
				this.valid[slot] = false;
				this.filled[slot] = false;
				uploads++;
				if (System.nanoTime() >= deadline) break;
			}
		}
	}

	private int slot(int x, int y, int z) {
		int mask = this.sections - 1;
		return (x & mask) | (y & mask) << this.bits | (z & mask) << 2 * this.bits;
	}

	private void clearTile(int slot) {
		ByteBuffer data = uploadTile.clear();
		MemoryUtil.memSet(data, 0);
		this.emitters[slot] = null;
		RenderSystem.getDevice().createCommandEncoder()
			.writeToTexture(this.blocks, data, 0, 0, slot % this.tilesWide * TILE, slot / this.tilesWide * TILE, TILE, TILE);
	}

	private void upload(ClientLevel level, LevelChunk chunk, int sectionX, int sectionY, int sectionZ, int slot) {
		ByteBuffer data = uploadTile.clear();
		MemoryUtil.memSet(data, 0);
		sectionEmitters.clear();
		int index = chunk.getSectionIndexFromSectionY(sectionY);
		LevelChunkSection[] sections = chunk.getSections();
		if (index >= 0 && index < sections.length && !sections[index].hasOnlyAir()) {
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						BlockState state = sections[index].getBlockState(x, y, z);
						if (!state.isAir()) {
							pos.set((sectionX << 4) + x, (sectionY << 4) + y, (sectionZ << 4) + z);
							int texel = (y + (z >> 2) * 16) * TILE + x + (z & 3) * 16;
							data.putInt(texel * 4, encode(level, pos, state));
							int emission = state.getLightEmission();
							if (emission > 0) {
								boolean lava = state.getFluidState().is(FluidTags.LAVA);
								if (!lava || sectionEmitters.size() < 64 * EMITTER_FLOATS) {
									boolean full = ColumnMesher.isFull(state) || lava;
									AABB box = full || state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()
										? new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
										: state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
									Vector3f c = emissionColor(level, pos, state)
										.mul((float) Math.pow(emission / 15.0, 0.75) * (lava ? 0.3F : 1.0F));
									sectionEmitters.add(pos.getX() + (float) box.getCenter().x);
									sectionEmitters.add(pos.getY() + (float) (full ? box.getCenter().y : box.minY + box.getYsize() * 0.8));
									sectionEmitters.add(pos.getZ() + (float) box.getCenter().z);
									sectionEmitters.add(full ? 0.9F : (float) Math.max(Math.max(box.getXsize(), box.getYsize()), box.getZsize()) * 0.6F);
									sectionEmitters.add(c.x);
									sectionEmitters.add(c.y);
									sectionEmitters.add(c.z);
									sectionEmitters.add(emitterReach(emission));
								}
							}
						}
					}
				}
			}
		}
		this.emitters[slot] = sectionEmitters.isEmpty() ? null : sectionEmitters.toFloatArray();
		RenderSystem.getDevice().createCommandEncoder()
			.writeToTexture(this.blocks, data, 0, 0, slot % this.tilesWide * TILE, slot / this.tilesWide * TILE, TILE, TILE);
	}

	public int collectNearestEmitters(Vec3 camera, float[] outPos, float[] outColor, int max) {
		if (max <= 0) {
			return 0;
		}
		if (this.bestScore.length < max) {
			this.bestScore = new float[max];
		}
		int found = 0;
		int weakest = 0;
		for (int s = 0; s < this.emitters.length; s++) {
			float[] list = this.valid[s] ? this.emitters[s] : null;
			if (list == null) {
				continue;
			}
			for (int i = 0; i < list.length; i += EMITTER_FLOATS) {
				float dx = (float) (list[i] - camera.x);
				float dy = (float) (list[i + 1] - camera.y);
				float dz = (float) (list[i + 2] - camera.z);
				float reach = list[i + 7];
				float d2 = dx * dx + dy * dy + dz * dz;
				float maxDist = reach + 24.0F;
				if (d2 > maxDist * maxDist) {
					continue;
				}
				float score = reach * reach / (1.5F + d2);
				if (found < max || score > this.bestScore[weakest]) {
					int insert = found < max ? found++ : weakest;
					this.bestScore[insert] = score;
					// Most candidates in dense areas cannot enter the list.
					if (found == max) {
						for (int k = 0; k < max; k++) {
							if (this.bestScore[k] < this.bestScore[weakest]) {
								weakest = k;
							}
						}
					}
					int at = insert * 4;
					outPos[at] = dx;
					outPos[at + 1] = dy;
					outPos[at + 2] = dz;
					outPos[at + 3] = reach;
					outColor[at] = list[i + 4];
					outColor[at + 1] = list[i + 5];
					outColor[at + 2] = list[i + 6];
					outColor[at + 3] = list[i + 3];
				}
			}
		}
		for (int k = found; k < max; k++) {
			int at = k * 4;
			outPos[at] = outPos[at + 1] = outPos[at + 2] = outPos[at + 3] = 0.0F;
			outColor[at] = outColor[at + 1] = outColor[at + 2] = outColor[at + 3] = 0.0F;
		}
		return found;
	}

	public static float emitterReach(int emission) {
		// Match vanilla's light level for torches and retain the soft radius of small candles.
		return Math.max(emission, 4.5F + emission * 0.55F);
	}

	private static boolean affectsLight(BlockState state) {
		return state.getLightEmission() > 0 || ColumnMesher.isFull(state);
	}

	/** rgb: surface or light colour. Alpha: 0 lets light through, 128 emits it, 255 blocks and reflects it. */
	private static int encode(ClientLevel level, BlockPos pos, BlockState state) {
		int emission = state.getLightEmission();
		if (emission > 0) {
			Vector3f color = emissionColor(level, pos, state).mul((float) Math.pow(emission / 15.0, 0.75) * 0.7F);
			return pack(color.x, color.y, color.z, 128);
		}
		if (ColumnMesher.isFull(state)) {
			int color = state.getMapColor(level, pos).col;
			return pack((color >> 16 & 255) / 255.0F, (color >> 8 & 255) / 255.0F, (color & 255) / 255.0F, 255);
		}
		return 0;
	}

	public static Vector3f emissionColor(ClientLevel level, BlockPos pos, BlockState state) {
		String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
		if (name.contains("soul")) {
			return new Vector3f(0.30F, 0.80F, 1.0F);
		}
		if (name.contains("copper") && name.contains("torch")) {
			return new Vector3f(0.25F, 1.0F, 0.54F);
		}
		if (name.contains("redstone")) {
			return new Vector3f(1.0F, 0.18F, 0.08F);
		}
		if (name.equals("sea_lantern")) {
			return new Vector3f(0.75F, 0.95F, 1.0F);
		}
		if (name.contains("candle")) {
			return new Vector3f(1.0F, 0.74F, 0.38F);
		}
		if (name.contains("torch") || name.contains("lantern") || name.contains("fire") || name.contains("lava")
			|| name.contains("furnace") || name.contains("glowstone") || name.contains("shroomlight")) {
			return new Vector3f(WARM);
		}
		int color = state.getMapColor(level, pos).col;
		if (color == 0) {
			return new Vector3f(WARM);
		}
		Vector3f rgb = new Vector3f(color >> 16 & 255, color >> 8 & 255, color & 255);
		return rgb.div(Math.max(rgb.x, Math.max(rgb.y, rgb.z)));
	}

	private static int pack(float r, float g, float b, int a) {
		return Math.round(r * 255.0F) | Math.round(g * 255.0F) << 8 | Math.round(b * 255.0F) << 16 | a << 24;
	}
}
