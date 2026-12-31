package dev.candela.distant;

import dev.candela.distant.mesh.SpanMesher;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.render.GpuTimer;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * Draws land beyond the render distance. Detail halves every time the distance doubles, so a cell stays about the same
 * size on screen. Tiles form a tree: each covers the area of four tiles of the next finer level and stands in for the
 * ones that are not built yet, so there are never holes. All meshing is on worker threads and uploads are limited.
 */
public final class FarTerrain {
	private static final int UBO_SIZE = new Std140SizeCalculator().putMat4f().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().get();
	private static final long REFRESH_NANOS = 250_000_000L;
	/** A tile whose land keeps changing is rebuilt at most this often. */
	private static final long REBUILD_NANOS = 2_000_000_000L;
	private static final long TILE_FADE_NANOS = 650_000_000L;
	private static final int UPLOADS_PER_FRAME = 4;
	/** Cells are 1, 2, 4 and 8 blocks wide. */
	private static final int LEVELS = 4;
	/** Keep in sync with far.glsl. */
	private static final double BLEND = 0.75;
	/** Tiles are built a little before they are needed and kept a little longer. */
	private static final double BUILD_MARGIN = 1.1;
	private static final double KEEP_MARGIN = 1.35;
	/** Slightly below the real blocks, so real terrain wins wherever both are drawn. */
	private static final float LOWERED = 0.25F;
	private static final VertexFormat FORMAT = VertexFormat.builder(0)
		.addAttribute("Position", GpuFormat.RGBA16_SINT)
		.addAttribute("Color", GpuFormat.RGBA8_UNORM)
		.build();
	private static final RenderPipeline FAR = pipeline(false, "far");
	/** Where two levels of detail meet. */
	private static final RenderPipeline BLENDED = pipeline(false, "far_blended", "BLENDED");
	/** Also hides the parts that real terrain already covers. Only tiles close to the camera need it. */
	private static final RenderPipeline NEAR = pipeline(false, "far_near", "BLENDED", "NEAR");
	private static final RenderPipeline GRASS = pipeline(true, "far_grass", "GRASS", "BLENDED");
	private static final RenderPipeline GRASS_NEAR = pipeline(true, "far_grass_near", "GRASS", "BLENDED", "NEAR");

	private static final class Tile {
		private final int level;
		private final int x;
		private final int z;
		private @Nullable GpuBuffer buffer;
		private int quads;
		private @Nullable GpuBuffer grassBuffer;
		private int grassQuads;
		private boolean built;
		private int version = -1;
		private boolean pending;
		private long builtAt;
		private long bornAt;
		private float minY;
		private float maxY;
		private FarSplit split = FarSplit.NONE;

		private Tile(int level, int x, int z) {
			this.level = level;
			this.x = x;
			this.z = z;
		}

		private int blocks() {
			return SpanMesher.CELLS << this.level;
		}

		/** Horizontal distance from the camera to the nearest point. */
		private double nearest() {
			double dx = Math.max(Math.abs((this.x + 0.5) * this.blocks() - camera.x) - this.blocks() * 0.5, 0.0);
			double dz = Math.max(Math.abs((this.z + 0.5) * this.blocks() - camera.z) - this.blocks() * 0.5, 0.0);
			return Math.sqrt(dx * dx + dz * dz);
		}

		private double furthest() {
			double dx = Math.abs((this.x + 0.5) * this.blocks() - camera.x) + this.blocks() * 0.5;
			double dz = Math.abs((this.z + 0.5) * this.blocks() - camera.z) + this.blocks() * 0.5;
			return Math.sqrt(dx * dx + dz * dz);
		}

		private float readiness(long now) {
			if (!this.built) {
				return 0.0F;
			}
			return Math.clamp((now - this.bornAt) / (float) TILE_FADE_NANOS, 0.0F, 1.0F);
		}

		private void close() {
			if (this.buffer != null) {
				this.buffer.close();
				this.buffer = null;
			}
			if (this.grassBuffer != null) {
				this.grassBuffer.close();
				this.grassBuffer = null;
			}
			this.quads = 0;
			this.grassQuads = 0;
		}
	}

	private record Built(Tile tile, SpanMesher.@Nullable Mesh mesh) {
	}

	public static final GpuTimer TIME = new GpuTimer();

	private static final Long2ObjectMap<Tile> TILES = new Long2ObjectOpenHashMap<>();
	private static final Queue<Tile> WAITING = new ArrayDeque<>();
	private static final Queue<Built> BUILT = new ConcurrentLinkedQueue<>();
	private static final List<Tile> ORDER = new ArrayList<>();
	private static final int MAX_PENDING = Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 1, 4);
	private static @Nullable ClientLevel level;
	private static @Nullable MappableRingBuffer ubo;
	private static @Nullable GpuBuffer indices;
	private static boolean ready;
	private static int pending;
	private static long lastRefresh;
	private static Vec3 camera = Vec3.ZERO;
	private static final FrustumIntersection FRUSTUM = new FrustumIntersection();
	private static int drawnQuads;
	private static int drawnGrassQuads;
	private static int drawnTiles;
	private static final float[] CHILD_READY = new float[4];
	private static final Identifier SHORT_GRASS = Identifier.withDefaultNamespace("block/short_grass");
	private static final Identifier FERN = Identifier.withDefaultNamespace("block/fern");

	private FarTerrain() {
	}

	private static RenderPipeline pipeline(boolean grass, String name, String... defines) {
		BindGroupLayout.Builder layout = BindGroupLayout.builder()
			.withUniform("Far", UniformType.UNIFORM_BUFFER)
			.withUniform("LightmapSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("FarMaskSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		if (grass) {
			layout.withUniform("BlocksSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		}
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/" + name))
			.withVertexShader(Candela.id("core/far"))
			.withFragmentShader(Candela.id("core/far"))
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(layout.build())
			.withPushConstantSize(32)
			.withVertexBinding(0, FORMAT)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN, true));
		if (grass) {
			builder.withCull(false);
		}
		for (String define : defines) {
			builder.withShaderDefine(define);
		}
		return builder.build();
	}

	/** Whether distant land is on screen, in which case the game's own fade at the render distance is switched off. */
	public static boolean active() {
		return ready && Settings.enabled && wanted(Minecraft.getInstance().level);
	}

	private static boolean wanted(@Nullable ClientLevel level) {
		return level != null && supported(level) && Settings.distantChunks() > renderDistance();
	}

	/** Dimensions with a roof have no surface worth showing. */
	static boolean supported(net.minecraft.world.level.Level level) {
		return !level.dimensionType().hasCeiling();
	}

	private static int renderDistance() {
		return Minecraft.getInstance().options.getEffectiveRenderDistance();
	}

	public static int drawnQuads() {
		return drawnQuads;
	}

	public static int drawnGrassQuads() {
		return drawnGrassQuads;
	}

	public static int drawnTiles() {
		return drawnTiles;
	}

	/** Tiles still to be built. */
	public static int unbuilt() {
		return (int) TILES.values().stream().filter(tile -> !tile.built).count();
	}

	/** Meshing queue and the quads held, split by level and facing. */
	public static String report() {
		StringBuilder out = new StringBuilder("waiting " + WAITING.size() + ", meshing " + pending + ", unbuilt " + unbuilt());
		for (int detail = 0; detail < LEVELS; detail++) {
			int at = detail;
			List<Tile> tiles = TILES.values().stream().filter(tile -> tile.level == at).toList();
			out.append(" | L").append(detail).append(": ").append(tiles.size()).append(" tiles, top ")
				.append(tiles.stream().mapToInt(tile -> tile.split.tops()).sum()).append(", wall ")
				.append(tiles.stream().mapToInt(tile -> tile.split.walls()).sum()).append(", under ")
				.append(tiles.stream().mapToInt(tile -> tile.split.unders()).sum()).append(", grass ")
				.append(tiles.stream().mapToInt(tile -> tile.grassQuads).sum());
		}
		return out.toString();
	}

	/** Bytes of vertex data on the GPU. */
	public static long memory() {
		return TILES.values().stream().mapToLong(tile -> (long) (tile.quads + tile.grassQuads) * SpanMesher.QUAD_BYTES).sum();
	}

	public static GpuTextureView fieldView() {
		return FarField.view();
	}

	public static float[] fieldUniform(Vec3 eye) {
		return FarField.uniform(eye, active());
	}

	/** xy: camera in mask pixels, z: mask size, w: 1 while distant land is drawn. */
	public static float[] maskUniform() {
		return ChunkMask.uniform(camera, active());
	}

	public static GpuTextureView maskView() {
		return ChunkMask.view();
	}

	public static void clear() {
		TILES.values().forEach(Tile::close);
		TILES.clear();
		ORDER.clear();
		WAITING.clear();
		FarField.clear();
		level = null;
		ready = false;
		eyeAbove = Double.NaN;
		ChunkMask.clear();
		indices = null;
		drawnQuads = 0;
		drawnGrassQuads = 0;
		drawnTiles = 0;
	}

	// The curved horizon, as horizon.glsl reads it: where the bend starts, amount / 2R, where the land is gone, amount.
	private static final float[] HORIZON = new float[4];
	private static final float[] FLAT = new float[4];
	/** Eye height above the sea that the curve is made for. It follows the camera over seconds. */
	private static double eyeAbove = Double.NaN;
	private static long eyeAt;
	private static float skyShift;

	/** How far the curve takes the horizon below a flat world's, in radians, about. */
	public static float skyShift() {
		return ready && Settings.enabled ? skyShift : 0.0F;
	}

	/** All zero while there is no curve. */
	public static float[] horizon() {
		return ready && Settings.enabled ? HORIZON : FLAT;
	}

	private static void bend(ClientLevel currentLevel, Vec3 eye, long now) {
		double end = Settings.distantChunks() * 16.0;
		double near = renderDistance() * 16.0;
		double start = Math.max(near + 32.0, Math.min(near * 1.3, end * 0.6));
		double above = Math.clamp(eye.y - currentLevel.getSeaLevel(), 4.0, 384.0);
		if (Double.isNaN(eyeAbove) || Math.abs(above - eyeAbove) > 150.0) {
			eyeAbove = above;
		} else {
			eyeAbove += (above - eyeAbove) * (1.0 - Math.exp(-Math.min(now - eyeAt, 1_000_000_000L) / 2.0E9));
		}
		eyeAt = now;
		float amount = Settings.horizon / 100.0F;
		// The sea's line of sight touches at this distance: near the land's end from the ground, well inside it from height,
		// where the fall is then plain to see.
		double high = Math.clamp((eyeAbove - 40.0) / 180.0, 0.0, 1.0);
		high *= high * (3.0 - 2.0 * high);
		double line = end * (0.9 - 0.25 * high);
		boolean curved = amount > 0.0F && start < end * 0.6;
		// Near the ground only half of it: the land there stands a few blocks over the sea, and with the whole bend the
		// horizon line came in front of the haze that hides it, as a hard edge.
		double near0 = 0.5 + 0.5 * Math.clamp((eyeAbove - 10.0) / 50.0, 0.0, 1.0);
		double k = curved ? amount * near0 * eyeAbove / (line * line - start * start) : 0.0;
		HORIZON[0] = (float) start;
		HORIZON[1] = (float) k;
		HORIZON[2] = (float) (end * (0.94 - 0.257 * high));
		HORIZON[3] = curved ? amount : 0.0F;
		// The horizon's dip below eye level, less what a flat world has anyway.
		skyShift = 0.0F;
		if (curved) {
			double touch = Math.min(Math.sqrt(start * start + eyeAbove / k), end);
			skyShift = (float) Math.max((eyeAbove + drop(touch)) / touch - eyeAbove / end, 0.0);
		}
	}

	/** horizon_drop of horizon.glsl. */
	private static float drop(double distance) {
		if (HORIZON[1] <= 0.0F || distance <= HORIZON[0]) {
			return 0.0F;
		}
		double d = Math.min(distance, HORIZON[2] * 1.22);
		double tail = Math.max(d - HORIZON[2] * 0.9, 0.0) / (HORIZON[2] * 0.15);
		return (float) ((d - HORIZON[0]) * (d - HORIZON[0]) * HORIZON[1] + 40.0 * HORIZON[3] * tail * tail * tail);
	}

	/** Everything that may not happen inside a render pass. Called once per frame, before the frame is drawn. */
	public static void prepare(ClientLevel currentLevel, Vec3 cameraPos, Matrix4fc projection, Matrix4fc viewRotation, @Nullable Vector3f lightDir) {
		FarField.view();
		acceptBuilt();
		if (currentLevel != level) {
			clear();
			level = currentLevel;
		}
		if (!wanted(currentLevel)) {
			ready = false;
			return;
		}
		camera = cameraPos;
		long now = System.nanoTime();
		if (now - lastRefresh > REFRESH_NANOS) {
			lastRefresh = now;
			refresh(currentLevel, now);
		}
		FarStore store = FarStore.of(currentLevel.dimension());
		FarField.update(store, cameraPos, lightDir, Settings.distantChunks(), true);
		while (pending < MAX_PENDING && !WAITING.isEmpty()) {
			build(store, WAITING.poll(), now);
		}
		Matrix4f viewProjection = new Matrix4f(projection).mul(viewRotation);
		FRUSTUM.set(viewProjection, false);
		ChunkMask.update(store, currentLevel, cameraPos, FRUSTUM);
		if (!ChunkMask.ready() || ORDER.isEmpty()) {
			ready = false;
			return;
		}

		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela far terrain", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, UBO_SIZE);
		}
		ready = true;
		bend(currentLevel, cameraPos, now);
		float[] origin = maskUniform();
		float nearEdge = (renderDistance() + 2) * 16.0F;
		float grassRange = Settings.fineDistant() ? 320.0F : 210.0F;
		TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		TextureAtlasSprite shortGrass = atlas.getSprite(SHORT_GRASS);
		TextureAtlasSprite fern = atlas.getSprite(FERN);
		ubo.rotate();
		try (GpuBufferSlice.MappedView view = ubo.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(view.data())
				.putMat4f(viewProjection)
				.putVec4(origin[0], origin[1], origin[2], nearEdge)
				.putVec4(detail(), finest(), LEVELS - 1, grassRange)
				.putVec4(shortGrass.getU0(), shortGrass.getV0(), shortGrass.getU1(), shortGrass.getV1())
				.putVec4(fern.getU0(), fern.getV0(), fern.getU1(), fern.getV1())
				.putVec4(BlockPalette.grassTintScale(), ChunkMask.tintRadius(), 0.0F, 0.0F)
				.putVec4(HORIZON[0], HORIZON[1], HORIZON[2], HORIZON[3]);
		}
		int most = 0;
		for (Tile tile : ORDER) {
			most = Math.max(most, Math.max(tile.quads, tile.grassQuads));
		}
		indices = most == 0 ? null : RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(most * 6);
	}

	/** Draws into the game's main pass after solid terrain, so hidden land is rejected by depth before shading. */
	public static void draw(RenderPass pass) {
		drawnQuads = 0;
		drawnGrassQuads = 0;
		drawnTiles = 0;
		if (!ready || indices == null || !Settings.enabled) {
			return;
		}
		GpuSampler sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GpuTextureView blocksView = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
		TIME.begin(pass);
		long now = System.nanoTime();
		double nearEdge = (renderDistance() + 2) * 16.0;
		double limit = Settings.distantChunks() * 16.0;
		float grassRange = Settings.fineDistant() ? 320.0F : 210.0F;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer offset = stack.malloc(32);
			RenderPipeline bound = null;
			for (Tile tile : ORDER) {
				if (tile.buffer == null) {
					continue;
				}
				double nearest = tile.nearest();
				double furthest = tile.furthest();
				Tile parent = tile.level == LEVELS - 1 ? null : TILES.get(key(tile.level + 1, tile.x >> 1, tile.z >> 1));
				float selfReady = tile.readiness(now);
				float parentReady = parent == null ? 0.0F : parent.readiness(now);
				int bits = tile.level | (parent != null && parent.built ? 8 : 0);
				float[] childReady = CHILD_READY;
				Arrays.fill(childReady, 0.0F);
				boolean allChildrenReady = tile.level > finest();
				boolean hasPartialChild = false;
				for (int i = 0; i < 4 && tile.level > finest(); i++) {
					Tile child = TILES.get(key(tile.level - 1, 2 * tile.x + (i & 1), 2 * tile.z + (i >> 1)));
					if (child != null && child.built) {
						bits |= 16 << i;
						childReady[i] = child.readiness(now);
						if (childReady[i] < 1.0F) {
							allChildrenReady = false;
							hasPartialChild = true;
						}
					} else {
						allChildrenReady = false;
					}
				}
				bits |= (Math.round(selfReady * 255.0F) & 255) << 8;
				bits |= (Math.round(parentReady * 255.0F) & 255) << 16;
				boolean finer = tile.level > finest() && nearest < start(tile.level) * Math.pow(2.0, BLEND / 2.0);
				boolean coarser = tile.level < LEVELS - 1 && furthest > start(tile.level + 1) * Math.pow(2.0, -BLEND / 2.0);
				if ((bits & 8) != 0 && parentReady >= 1.0F && nearest > start(tile.level + 1) * Math.pow(2.0, BLEND / 2.0)
					|| allChildrenReady && furthest < start(tile.level) * Math.pow(2.0, -BLEND / 2.0) || nearest > limit) {
					continue;
				}
				float x = (float) (tile.x * (double) tile.blocks() - camera.x);
				float y = (float) -camera.y - LOWERED;
				float z = (float) (tile.z * (double) tile.blocks() - camera.z);
				if (!FRUSTUM.testAab(x, y + tile.minY - drop(furthest), z, x + tile.blocks(), y + tile.maxY - drop(nearest), z + tile.blocks())) {
					continue;
				}
				RenderPipeline wanted = nearest < nearEdge ? NEAR : finer || coarser || selfReady < 1.0F || hasPartialChild ? BLENDED : FAR;
				if (wanted != bound) {
					pass.setPipeline(RenderSystem.getCompiledPipeline(wanted, pass.activeSubpass()));
					pass.setUniform("Fog", RenderSystem.getShaderFog());
					pass.setUniform("Far", ubo.currentBuffer());
					pass.setUniform("LightmapSampler", Minecraft.getInstance().gameRenderer.lightmap(), sampler);
					pass.setUniform("FarMaskSampler", ChunkMask.view(), sampler);
					pass.setIndexBuffer(indices, RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).type());
					bound = wanted;
				}
				offset.putFloat(0, x).putFloat(4, y).putFloat(8, z).putInt(12, bits)
					.putFloat(16, childReady[0]).putFloat(20, childReady[1]).putFloat(24, childReady[2]).putFloat(28, childReady[3]);
				pass.pushConstants(offset);
				pass.setVertexBuffer(0, tile.buffer.slice());
				pass.drawIndexed(tile.quads * 6, 1, 0, 0, 0);
				drawnQuads += tile.quads;
				drawnTiles++;
			}

			for (Tile tile : ORDER) {
				if (tile.grassBuffer == null || tile.grassQuads == 0) {
					continue;
				}
				double nearest = tile.nearest();
				if (nearest >= grassRange || nearest > limit) {
					continue;
				}
				double furthest = tile.furthest();
				Tile parent = TILES.get(key(tile.level + 1, tile.x >> 1, tile.z >> 1));
				float selfReady = tile.readiness(now);
				float parentReady = parent == null ? 0.0F : parent.readiness(now);
				int bits = tile.level | (parent != null && parent.built ? 8 : 0);
				float[] childReady = CHILD_READY;
				Arrays.fill(childReady, 0.0F);
				boolean allChildrenReady = tile.level > finest();
				for (int i = 0; i < 4 && tile.level > finest(); i++) {
					Tile child = TILES.get(key(tile.level - 1, 2 * tile.x + (i & 1), 2 * tile.z + (i >> 1)));
					if (child != null && child.built) {
						bits |= 16 << i;
						childReady[i] = child.readiness(now);
						if (childReady[i] < 1.0F) allChildrenReady = false;
					} else {
						allChildrenReady = false;
					}
				}
				if ((bits & 8) != 0 && parentReady >= 1.0F && nearest > start(tile.level + 1) * Math.pow(2.0, BLEND / 2.0)
					|| allChildrenReady && furthest < start(tile.level) * Math.pow(2.0, -BLEND / 2.0)) {
					continue;
				}
				float x = (float) (tile.x * (double) tile.blocks() - camera.x);
				float y = (float) -camera.y - LOWERED;
				float z = (float) (tile.z * (double) tile.blocks() - camera.z);
				if (!FRUSTUM.testAab(x, y + tile.minY - drop(furthest), z, x + tile.blocks(), y + tile.maxY - drop(nearest), z + tile.blocks())) {
					continue;
				}
				bits |= (Math.round(selfReady * 255.0F) & 255) << 8;
				bits |= (Math.round(parentReady * 255.0F) & 255) << 16;
				RenderPipeline wanted = nearest < nearEdge ? GRASS_NEAR : GRASS;
				if (wanted != bound) {
					pass.setPipeline(RenderSystem.getCompiledPipeline(wanted, pass.activeSubpass()));
					pass.setUniform("Fog", RenderSystem.getShaderFog());
					pass.setUniform("Far", ubo.currentBuffer());
					pass.setUniform("LightmapSampler", Minecraft.getInstance().gameRenderer.lightmap(), sampler);
					pass.setUniform("FarMaskSampler", ChunkMask.view(), sampler);
					pass.setUniform("BlocksSampler", blocksView, sampler);
					pass.setIndexBuffer(indices, RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).type());
					bound = wanted;
				}
				offset.putFloat(0, x).putFloat(4, y).putFloat(8, z).putInt(12, bits)
					.putFloat(16, childReady[0]).putFloat(20, childReady[1]).putFloat(24, childReady[2]).putFloat(28, childReady[3]);
				pass.pushConstants(offset);
				pass.setVertexBuffer(0, tile.grassBuffer.slice());
				pass.drawIndexed(tile.grassQuads * 6, 1, 0, 0, 0);
				drawnGrassQuads += tile.grassQuads;
			}
		}
		TIME.end(pass);
	}

	private static int finest() {
		return Settings.fineDistant() ? 0 : 1;
	}

	/** Where cells become 2 blocks wide. Drawn in from the setting's distance, which held too many quads for rough land. */
	private static float detail() {
		return Settings.detailDistance() * 0.875F;
	}

	/** Distance in blocks at which a level takes over from the finer one. */
	private static double start(int level) {
		return detail() * Math.pow(2.0, level - 1);
	}

	private static long key(int level, int x, int z) {
		return (long) level << 60 | (x & 0x3FFFFFFFL) << 30 | z & 0x3FFFFFFFL;
	}

	private static void refresh(ClientLevel level, long now) {
		FarStore store = FarStore.of(level.dimension());
		int blocks = Settings.distantChunks() * 16;
		int centerX = Math.floorDiv(Mth.floor(camera.x), FarRegion.BLOCKS);
		int centerZ = Math.floorDiv(Mth.floor(camera.z), FarRegion.BLOCKS);
		int radius = blocks / FarRegion.BLOCKS + 1;
		for (int z = centerZ - radius; z <= centerZ + radius; z++) {
			for (int x = centerX - radius; x <= centerX + radius; x++) {
				store.region(x, z);
			}
		}
		store.evict(centerX, centerZ, radius + 2);
		if (Settings.fineDistant()) {
			store.keepFine(centerX, centerZ, Mth.ceil(reach(0) * BUILD_MARGIN / FarRegion.BLOCKS));
		}

		for (int detail = finest(); detail < LEVELS; detail++) {
			int size = SpanMesher.CELLS << detail;
			double reach = Math.min(reach(detail) * BUILD_MARGIN, blocks);
			int fromX = Math.floorDiv(Mth.floor(camera.x - reach), size);
			int toX = Math.floorDiv(Mth.floor(camera.x + reach), size);
			int fromZ = Math.floorDiv(Mth.floor(camera.z - reach), size);
			int toZ = Math.floorDiv(Mth.floor(camera.z + reach), size);
			for (int z = fromZ; z <= toZ; z++) {
				for (int x = fromX; x <= toX; x++) {
					long key = key(detail, x, z);
					if (!TILES.containsKey(key)) {
						Tile tile = new Tile(detail, x, z);
						if (tile.nearest() < reach) {
							TILES.put(key, tile);
						}
					}
				}
			}
		}
		TILES.values().removeIf(tile -> {
			if (tile.level >= finest() && tile.nearest() <= Math.min(reach(tile.level) * KEEP_MARGIN, blocks + tile.blocks())) {
				return false;
			}
			tile.close();
			return true;
		});

		// Coarse tiles first, because they cover for all the others.
		ORDER.clear();
		ORDER.addAll(TILES.values());
		ORDER.sort(Comparator.<Tile>comparingInt(tile -> tile.built ? 0 : -tile.level - 1).thenComparingDouble(Tile::nearest));
		WAITING.clear();
		for (Tile tile : ORDER) {
			if (!tile.pending && tile.version != version(store, tile) && (!tile.built || now - tile.builtAt > REBUILD_NANOS << tile.level)) {
				WAITING.add(tile);
			}
		}
		// Drawing goes from near to far, so hidden pixels are rejected early.
		ORDER.sort(Comparator.comparingDouble(Tile::nearest));
	}

	/** Distance up to which a level is needed. */
	private static double reach(int level) {
		return level == LEVELS - 1 ? Double.MAX_VALUE / 4.0 : start(level + 1) * Math.pow(2.0, BLEND / 2.0);
	}

	/** Changes whenever the land below a tile does. -1 while it is still being read from disk. */
	private static int version(FarStore store, Tile tile) {
		int version = 0;
		int last = Math.max(tile.blocks() / FarRegion.BLOCKS, 1) - 1;
		int regionX = Math.floorDiv(tile.x * tile.blocks(), FarRegion.BLOCKS);
		int regionZ = Math.floorDiv(tile.z * tile.blocks(), FarRegion.BLOCKS);
		for (int z = regionZ; z <= regionZ + last; z++) {
			for (int x = regionX; x <= regionX + last; x++) {
				FarRegion region = store.existing(x, z);
				if (region != null && !region.loaded) {
					return -1;
				}
				version += region == null ? 0 : region.version();
			}
		}
		return version;
	}

	private static void build(FarStore store, Tile tile, long now) {
		tile.pending = true;
		tile.version = version(store, tile);
		tile.builtAt = now;
		pending++;
		Util.backgroundExecutor().execute(() -> {
			SpanMesher.Mesh mesh = null;
			try {
				mesh = SpanMesher.mesh(store, tile.level, tile.x, tile.z);
			} finally {
				BUILT.add(new Built(tile, mesh));
			}
		});
	}

	private static void acceptBuilt() {
		long deadline = System.nanoTime() + 300_000L;
		for (int i = 0; i < UPLOADS_PER_FRAME; i++) {
			if (i > 0 && System.nanoTime() >= deadline) break;
			Built built = BUILT.poll();
			if (built == null) {
				return;
			}
			pending--;
			Tile tile = built.tile;
			tile.pending = false;
			if (built.mesh == null) {
				continue;
			}
			ByteBuffer vertices = built.mesh.vertices();
			ByteBuffer grassVertices = built.mesh.grassVertices();
			try {
				// The tile may have been dropped while it was being built.
				if (TILES.get(key(tile.level, tile.x, tile.z)) != tile) {
					continue;
				}
				long now = System.nanoTime();
				if (!tile.built) {
					tile.bornAt = ready ? now : now - TILE_FADE_NANOS;
				}
				tile.close();
				tile.built = true;
				tile.split = vertices == null ? FarSplit.NONE : FarSplit.of(vertices);
				if (vertices != null) {
					tile.quads = vertices.remaining() / SpanMesher.QUAD_BYTES;
					tile.buffer = RenderSystem.getDevice().createBuffer(() -> "Candela far tile", GpuBuffer.USAGE_VERTEX, vertices);
				}
				if (grassVertices != null) {
					tile.grassQuads = grassVertices.remaining() / SpanMesher.QUAD_BYTES;
					tile.grassBuffer = RenderSystem.getDevice().createBuffer(() -> "Candela far grass", GpuBuffer.USAGE_VERTEX, grassVertices);
				}
				if (vertices != null || grassVertices != null) {
					tile.minY = built.mesh.minHeight() / (float) FarRegion.HEIGHT_SCALE;
					tile.maxY = built.mesh.maxHeight() / (float) FarRegion.HEIGHT_SCALE;
				}
			} finally {
				if (vertices != null) {
					MemoryUtil.memFree(vertices);
				}
				if (grassVertices != null) {
					MemoryUtil.memFree(grassVertices);
				}
			}
		}
	}
}
