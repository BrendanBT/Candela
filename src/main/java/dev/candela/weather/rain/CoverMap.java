package dev.candela.weather.rain;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.system.MemoryUtil;

/**
 * The top of every column around the camera, exact to one block: what keeps rain out from under roofs.
 * A column keeps its texel while the camera moves (world position modulo the size). Loaded chunks only.
 */
public final class CoverMap {
	static final int SIZE = 128;
	/** Top of a column nothing is known about: no rain there. */
	private static final float UNKNOWN = 4096;
	/** What a drop lands on, for its splash. */
	private static final float HARD = 0, SOFT = 1, WATER = 2;
	/** Rows looked at again each frame, so the whole map is fresh within 16. */
	private static final int ROWS = 8;
	/** How far from the eye, on both axes, the space under roofs is looked for. */
	private static final int NEAR = 28;
	/** The thickest roof with a space under it, and the deepest space looked for. */
	private static final int THICK = 4, DEEP = 16;
	private static final float[] CELLS = new float[SIZE * SIZE * 4];
	private static final Set<Long> DIRTY = new HashSet<>();
	private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static int x0, z0, row;
	private static boolean changed;
	private static float highest;
	private static GpuTexture texture;
	private static GpuTextureView view;

	private CoverMap() {
	}

	public static void blockChanged(BlockPos pos) {
		// The cap only matters in long dry spells; the round-robin finds what is skipped.
		if (world.get() != null && DIRTY.size() < 4096) DIRTY.add((long) pos.getX() << 32 | pos.getZ() & 0xFFFFFFFFL);
	}

	static void update(ClientLevel level, int eyeX, int eyeZ) {
		int x = eyeX - SIZE / 2, z = eyeZ - SIZE / 2;
		if (!world.refersTo(level)) {
			world = new WeakReference<>(level);
			DIRTY.clear();
			x0 = x;
			z0 = z;
			for (int j = 0; j < SIZE; j++) for (int i = 0; i < SIZE; i++) {
				sample(level, i, j);
				space(level, i, j);
			}
			changed = true;
		} else if (x != x0 || z != z0) {
			int oldX = x0, oldZ = z0;
			x0 = x;
			z0 = z;
			// Only texels that now stand for another column are read at once.
			for (int j = 0; j < SIZE; j++) {
				for (int i = 0; i < SIZE; i++) {
					int atX = column(x, i), atZ = column(z, j);
					if (atX != column(oldX, i) || atZ != column(oldZ, j)) {
						sample(level, i, j);
						space(level, i, j);
					} else if ((near(x, atX) && near(z, atZ)) != (near(oldX, atX) && near(oldZ, atZ))) {
						space(level, i, j);
					}
				}
			}
		}
		Rain.scanNanos = 0;
		for (int n = 0; n < ROWS; n++, row = (row + 1) % SIZE) {
			for (int i = 0; i < SIZE; i++) sample(level, i, row);
			if (!near(z0, column(z0, row))) continue;
			long start = System.nanoTime();
			for (int dx = -NEAR; dx <= NEAR; dx++) space(level, x0 + SIZE / 2 + dx & SIZE - 1, row);
			Rain.scanNanos += System.nanoTime() - start;
		}
		for (long key : DIRTY) {
			int dx = (int) (key >> 32), dz = (int) key;
			if (dx >= x0 && dx < x0 + SIZE && dz >= z0 && dz < z0 + SIZE) {
				sample(level, dx & SIZE - 1, dz & SIZE - 1);
				space(level, dx & SIZE - 1, dz & SIZE - 1);
			}
		}
		DIRTY.clear();
		if (changed) upload();
	}

	/** The world column this texel holds in a window that starts at the given block. */
	private static int column(int start, int texel) {
		return start + Math.floorMod(texel - start, SIZE);
	}

	/** Whether a block column is near the eye on one axis, in a window that starts at the given block. */
	private static boolean near(int start, int block) {
		return Math.abs(block - start - SIZE / 2) <= NEAR;
	}

	private static void sample(ClientLevel level, int i, int j) {
		int x = column(x0, i), z = column(z0, j);
		float top = UNKNOWN, type = 0, ground = HARD;
		var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
		if (chunk != null) {
			int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
			if (y < level.getMinY()) {
				top = y = level.getMinY();
				POS.set(x, y, z);
			} else {
				var state = chunk.getBlockState(POS.set(x, y, z));
				var shape = state.getCollisionShape(level, POS);
				double height = shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
				var fluid = state.getFluidState();
				if (fluid.is(FluidTags.WATER)) ground = WATER;
				else if (state.is(BlockTags.LEAVES) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK) || shape.isEmpty()) ground = SOFT;
				if (!fluid.isEmpty()) height = Math.max(height, fluid.getHeight(level, POS));
				top = (float) (y + height);
			}
			POS.set(x, y + 1, z);
			Biome.Precipitation kind = level.getBiome(POS).value().getPrecipitationAt(POS, level.getSeaLevel());
			type = kind == Biome.Precipitation.NONE ? 0 : kind == Biome.Precipitation.SNOW ? -1 : 1;
		}
		int at = (j * SIZE + i) * 4;
		if (CELLS[at] != top || CELLS[at + 1] != type || CELLS[at + 2] != ground) {
			CELLS[at] = top;
			CELLS[at + 1] = type;
			CELLS[at + 2] = ground;
			changed = true;
		}
	}

	/** Keeps the open air under a thin roof, ceiling and floor in one number; 0 where there is none or it is too far away. */
	private static void space(ClientLevel level, int i, int j) {
		int x = column(x0, i), z = column(z0, j);
		float space = 0;
		var chunk = near(x0, x) && near(z0, z) ? level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) : null;
		if (chunk != null) {
			int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15), bottom = level.getMinY();
			if (top >= bottom) {
				int open = top - 1;
				while (open >= top - THICK && solid(chunk, x, open, z)) open--;
				if (open >= top - THICK) {
					int floor = open;
					while (floor > bottom && floor > open - DEEP && !solid(chunk, x, floor - 1, z)) floor--;
					space = (open + 1 + 2048) * 4096 + floor + 2048;
				}
			}
		}
		int at = (j * SIZE + i) * 4 + 3;
		if (CELLS[at] != space) {
			CELLS[at] = space;
			changed = true;
		}
	}

	private static boolean solid(ChunkAccess chunk, int x, int y, int z) {
		return Heightmap.Types.MOTION_BLOCKING.isOpaque().test(chunk.getBlockState(POS.set(x, y, z)));
	}

	private static void upload() {
		var device = RenderSystem.getDevice();
		if (texture == null) {
			texture = device.createTexture("Candela rain cover", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
				GpuFormat.RGBA32_FLOAT, SIZE, SIZE, 1, 1);
			view = device.createTextureView(texture);
		}
		highest = -2048;
		for (int at = 0; at < CELLS.length; at += 4) {
			if (CELLS[at] < UNKNOWN) highest = Math.max(highest, CELLS[at]);
		}
		ByteBuffer pixels = MemoryUtil.memAlloc(CELLS.length * Float.BYTES);
		try {
			pixels.asFloatBuffer().put(CELLS);
			device.createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, SIZE, SIZE);
		} finally {
			MemoryUtil.memFree(pixels);
		}
		changed = false;
	}

	static GpuTextureView view() {
		return view;
	}

	/** The kept top of a block column, leaves counted, or NaN where nothing is known. */
	static float top(int x, int z) {
		if (x < x0 || x >= x0 + SIZE || z < z0 || z >= z0 + SIZE) return Float.NaN;
		float top = CELLS[((z & SIZE - 1) * SIZE + (x & SIZE - 1)) * 4];
		return top < UNKNOWN ? top : Float.NaN;
	}

	/** The highest known top: a march above it can stop. */
	static float highest() {
		return highest;
	}
}
