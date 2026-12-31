package dev.candela.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.lwjgl.system.MemoryUtil;

/**
 * How low the sky reaches around the camera: 128x128 cells of 4 blocks, wrapped by world position. Each holds the
 * lowest roof within a few blocks, so porches, overhangs and cave mouths still count as open. Read by sky_vis.glsl.
 */
final class SkyMap {
	private static final int SIZE = 128;
	private static final int CELL = 4;
	/** Rows looked at again each frame, so the whole map is fresh within 32. */
	private static final int ROWS = 4;
	private static final float UNKNOWN = 8192.0F;
	/** The lowest roof inside each cell, before neighbours are taken into account. */
	private static final float[] OWN = new float[SIZE * SIZE];
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static int x0, z0, row;
	private static boolean changed;
	private static GpuTexture texture;
	private static GpuTextureView view;

	private SkyMap() {
	}

	static void update(ClientLevel level, BlockPos camera) {
		int x = Math.floorDiv(camera.getX(), CELL) - SIZE / 2, z = Math.floorDiv(camera.getZ(), CELL) - SIZE / 2;
		if (!world.refersTo(level)) {
			world = new WeakReference<>(level);
			x0 = x;
			z0 = z;
			for (int j = 0; j < SIZE; j++) for (int i = 0; i < SIZE; i++) sample(level, i, j);
			changed = true;
		} else if (x != x0 || z != z0) {
			int oldX = x0, oldZ = z0;
			x0 = x;
			z0 = z;
			for (int j = 0; j < SIZE; j++) {
				for (int i = 0; i < SIZE; i++) {
					if (column(x, i) != column(oldX, i) || column(z, j) != column(oldZ, j)) sample(level, i, j);
				}
			}
		}
		for (int n = 0; n < ROWS; n++, row = (row + 1) % SIZE) {
			for (int i = 0; i < SIZE; i++) sample(level, i, row);
		}
		if (changed) upload();
	}

	static GpuTextureView view() {
		return view;
	}

	/** The world cell this texel holds in a window that starts at the given cell. */
	private static int column(int start, int texel) {
		return start + Math.floorMod(texel - start, SIZE);
	}

	private static void sample(ClientLevel level, int i, int j) {
		int x = column(x0, i) * CELL, z = column(z0, j) * CELL;
		var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
		float low = UNKNOWN;
		if (chunk != null) {
			for (int n = 0; n < 4; n++) {
				int dx = 1 + (n & 1) * 2, dz = 1 + (n >> 1) * 2;
				low = Math.min(low, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x + dx & 15, z + dz & 15) + 1);
			}
		}
		if (OWN[j * SIZE + i] != low) {
			OWN[j * SIZE + i] = low;
			changed = true;
		}
	}

	private static void upload() {
		var device = RenderSystem.getDevice();
		if (texture == null) {
			texture = device.createTexture("Candela sky map", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
				GpuFormat.R32_FLOAT, SIZE, SIZE, 1, 1);
			view = device.createTextureView(texture);
		}
		ByteBuffer pixels = MemoryUtil.memAlloc(SIZE * SIZE * Float.BYTES);
		try {
			var out = pixels.asFloatBuffer();
			for (int j = 0; j < SIZE; j++) {
				for (int i = 0; i < SIZE; i++) out.put(j * SIZE + i, lowestNear(i, j));
			}
			device.createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, SIZE, SIZE);
		} finally {
			MemoryUtil.memFree(pixels);
		}
		changed = false;
	}

	private static float lowestNear(int i, int j) {
		float low = UNKNOWN;
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++) low = Math.min(low, OWN[(j + dz & SIZE - 1) * SIZE + (i + dx & SIZE - 1)]);
		}
		return low;
	}
}
