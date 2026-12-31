package dev.candela.distant;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Toroidal world-aligned height, upstream sun shadow plane, valley AO, and coarse surface albedo field at 4 blocks/texel.
 * Built asynchronously on worker threads so distant terrain lighting, mountain shadows, and mountain reflections cost almost nothing on the GPU.
 */
public final class FarField {
	public static final int CELL_BLOCKS = 4;
	private static final long UPDATE_NANOS = 200_000_000L;
	/** Land that only changed, without the camera or the light moving, can wait longer. */
	private static final long VERSION_UPDATE_NANOS = 2_000_000_000L;
	private static final int AO_RADIUS = 6;

	private record Data(int generation, int size, short[] pixels) {
	}

	/** Working arrays, reused between builds. Only one build runs at a time. */
	private static final class Scratch {
		private final int size;
		private final float[] height;
		private final short[] color;
		private final float[] sum;
		private final int[] count;
		private final float[] occlusion;
		private final float[] shadow;
		private final short[] pixels;

		private Scratch(int size) {
			int n = size * size;
			this.size = size;
			this.height = new float[n];
			this.color = new short[n];
			this.sum = new float[n];
			this.count = new int[n];
			this.occlusion = new float[n];
			this.shadow = new float[n];
			this.pixels = new short[n * 4];
		}
	}

	private static @Nullable Scratch scratch;
	/** Raised by clear(), so that results of builds started before it are thrown away. */
	private static int generation;

	private static @Nullable GpuTexture texture;
	private static @Nullable GpuTextureView view;
	private static int currentSize;
	private static volatile @Nullable Data readyData;
	private static volatile boolean pending;
	private static boolean hasValidField;
	private static int lastCellX;
	private static int lastCellZ;
	private static long lastVersionSum = -1L;
	private static final Vector3f lastLight = new Vector3f();
	private static long lastSchedule;

	private FarField() {
	}

	public static GpuTextureView view() {
		if (view == null) {
			createTexture(2);
		}
		return view;
	}

	public static float[] uniform(Vec3 eye, boolean active) {
		if (!active || !hasValidField || texture == null) {
			return new float[] {0.0F, 0.0F, 1.0F, 0.0F};
		}
		int size = texture.getWidth(0);
		return new float[] {(float) Mth.positiveModulo(eye.x / CELL_BLOCKS, size), (float) Mth.positiveModulo(eye.z / CELL_BLOCKS, size), size, 1.0F};
	}

	public static void clear() {
		generation++;
		scratch = null;
		hasValidField = false;
		readyData = null;
		lastVersionSum = -1L;
	}

	static void update(FarStore store, Vec3 camera, @Nullable Vector3f lightDir, int distantChunks, boolean active) {
		Data upload = readyData;
		if (upload != null) {
			readyData = null;
			if (upload.generation == generation) {
				upload(upload);
			}
		}
		// Published pixels are uploaded before the next build may write over them. pending must be read first.
		if (!active || lightDir == null || pending || readyData != null) {
			return;
		}
		long now = System.nanoTime();
		boolean sunJumped = !hasValidField || lightDir.dot(lastLight) < 0.995F;
		if (!sunJumped && now - lastSchedule < UPDATE_NANOS) {
			return;
		}
		int size = Math.clamp(Mth.smallestEncompassingPowerOfTwo(Math.max(distantChunks, 32) * 8), 256, 1024);
		int cellX = Math.floorDiv(Mth.floor(camera.x), CELL_BLOCKS);
		int cellZ = Math.floorDiv(Mth.floor(camera.z), CELL_BLOCKS);
		long versionSum = 0L;
		for (FarRegion region : store.regions()) {
			versionSum += region.version() + (region.loaded ? 1L : 0L);
		}
		if (size == currentSize && hasValidField && Math.abs(cellX - lastCellX) < 8 && Math.abs(cellZ - lastCellZ) < 8
				&& lightDir.dot(lastLight) >= 0.99995F
				&& (versionSum == lastVersionSum || now - lastSchedule < VERSION_UPDATE_NANOS)) {
			return;
		}
		lastSchedule = now;
		lastCellX = cellX;
		lastCellZ = cellZ;
		lastVersionSum = versionSum;
		lastLight.set(lightDir);
		Vector3f light = new Vector3f(lightDir);
		if (scratch == null || scratch.size != size) {
			scratch = new Scratch(size);
		}
		Scratch work = scratch;
		int started = generation;
		pending = true;
		Util.backgroundExecutor().execute(() -> {
			try {
				readyData = build(work, store, started, cellX, cellZ, light);
			} finally {
				pending = false;
			}
		});
	}

	private static Data build(Scratch work, FarStore store, int started, int centerX, int centerZ, Vector3f light) {
		int size = work.size;
		int n = size * size;
		float[] hGrid = work.height;
		short[] cGrid = work.color;
		int half = size / 2;
		int lastRx = Integer.MIN_VALUE;
		int lastRz = Integer.MIN_VALUE;
		FarRegion region = null;
		for (int lz = 0; lz < size; lz++) {
			int wz = centerZ - half + lz;
			int rz = Math.floorDiv(wz, 64);
			int cz = Math.floorMod(wz, 64);
			int row = lz * size;
			for (int lx = 0; lx < size; lx++) {
				int wx = centerX - half + lx;
				int rx = Math.floorDiv(wx, 64);
				if (rx != lastRx || rz != lastRz) {
					region = store.existing(rx, rz);
					lastRx = rx;
					lastRz = rz;
				}
				int idx = row + lx;
				if (region == null) {
					hGrid[idx] = Float.NaN;
					cGrid[idx] = 0;
					continue;
				}
				long cell = region.cell(1, Math.floorMod(wx, 64), cz);
				short rawH = FarRegion.height(cell);
				if (rawH == FarRegion.NO_HEIGHT) {
					hGrid[idx] = Float.NaN;
					cGrid[idx] = 0;
				} else {
					hGrid[idx] = rawH / (float) FarRegion.HEIGHT_SCALE;
					int color = FarRegion.color(cell);
					int r5 = (color >> 19) & 31;
					int g5 = (color >> 11) & 31;
					int b5 = (color >> 3) & 31;
					int water = (rawH & (FarRegion.HEIGHT_SCALE - 1)) == FarRegion.HEIGHT_SCALE - 1 ? 0x8000 : 0;
					cGrid[idx] = (short) (water | (r5 << 10) | (g5 << 5) | b5);
				}
			}
		}

		// Separable 2-pass box average over valid heights for valley/cliff-base AO.
		float[] hSum = work.sum;
		int[] hCnt = work.count;
		for (int z = 0; z < size; z++) {
			int row = z * size;
			float sum = 0.0F;
			int cnt = 0;
			for (int x = 0; x < Math.min(AO_RADIUS, size); x++) {
				float h = hGrid[row + x];
				if (!Float.isNaN(h)) {
					sum += h;
					cnt++;
				}
			}
			for (int x = 0; x < size; x++) {
				int add = x + AO_RADIUS;
				if (add < size) {
					float h = hGrid[row + add];
					if (!Float.isNaN(h)) {
						sum += h;
						cnt++;
					}
				}
				int rem = x - AO_RADIUS - 1;
				if (rem >= 0) {
					float h = hGrid[row + rem];
					if (!Float.isNaN(h)) {
						sum -= h;
						cnt--;
					}
				}
				hSum[row + x] = sum;
				hCnt[row + x] = cnt;
			}
		}
		float[] aoGrid = work.occlusion;
		for (int x = 0; x < size; x++) {
			float sum = 0.0F;
			int cnt = 0;
			for (int z = 0; z < Math.min(AO_RADIUS, size); z++) {
				int idx = z * size + x;
				sum += hSum[idx];
				cnt += hCnt[idx];
			}
			for (int z = 0; z < size; z++) {
				int add = z + AO_RADIUS;
				if (add < size) {
					int idx = add * size + x;
					sum += hSum[idx];
					cnt += hCnt[idx];
				}
				int rem = z - AO_RADIUS - 1;
				if (rem >= 0) {
					int idx = rem * size + x;
					sum -= hSum[idx];
					cnt -= hCnt[idx];
				}
				int idx = z * size + x;
				float h = hGrid[idx];
				if (Float.isNaN(h) || cnt == 0) {
					aoGrid[idx] = 1.0F;
				} else {
					float avg = sum / cnt;
					aoGrid[idx] = h < avg ? Math.clamp(1.0F - 0.035F * (avg - h), 0.58F, 1.0F) : 1.0F;
				}
			}
		}

		// O(N) upstream sun/moon shadow plane sweep along -lightDir.xz.
		float[] sGrid = work.shadow;
		float lx = light.x;
		float lz = light.z;
		float horiz = (float) Math.hypot(lx, lz);
		if (light.y <= 0.005F || horiz < 1.0e-4F) {
			for (int i = 0; i < n; i++) {
				sGrid[i] = Float.isNaN(hGrid[i]) ? -128.0F : hGrid[i] - 0.5F;
			}
		} else if (Math.abs(lz) <= 1.0e-4F) {
			int step = lx > 0.0F ? -1 : 1;
			int startX = lx > 0.0F ? size - 1 : 0;
			float drop = CELL_BLOCKS * (light.y / horiz);
			for (int z = 0; z < size; z++) {
				int row = z * size;
				float castY = -128.0F;
				for (int x = startX; x >= 0 && x < size; x += step) {
					int idx = row + x;
					float h = hGrid[idx];
					sGrid[idx] = Float.isNaN(h) ? castY : Math.max(h - 0.35F, castY);
					if (!Float.isNaN(h)) {
						castY = Math.max(castY, h);
					}
					castY = Math.max(-128.0F, castY - drop);
				}
			}
		} else {
			float ux = lx / horiz;
			float uz = lz / horiz;
			float drop = CELL_BLOCKS * (light.y / horiz) / Math.max(Math.abs(ux), Math.abs(uz));
			if (Math.abs(ux) >= Math.abs(uz)) {
				int stepX = ux > 0.0F ? -1 : 1;
				int startX = ux > 0.0F ? size - 1 : 0;
				float slopeZ = -uz / Math.abs(ux);
				for (int z0 = -size; z0 < size * 2; z0++) {
					float castY = -128.0F;
					float fz = z0;
					for (int x = startX; x >= 0 && x < size; x += stepX, fz += slopeZ) {
						int z = Math.round(fz);
						if (z < 0 || z >= size) {
							castY = Math.max(-128.0F, castY - drop);
							continue;
						}
						int idx = z * size + x;
						float h = hGrid[idx];
						sGrid[idx] = Float.isNaN(h) ? castY : Math.max(h - 0.35F, castY);
						if (!Float.isNaN(h)) {
							castY = Math.max(castY, h);
						}
						castY = Math.max(-128.0F, castY - drop);
					}
				}
			} else {
				int stepZ = uz > 0.0F ? -1 : 1;
				int startZ = uz > 0.0F ? size - 1 : 0;
				float slopeX = -ux / Math.abs(uz);
				for (int x0 = -size; x0 < size * 2; x0++) {
					float castY = -128.0F;
					float fx = x0;
					for (int z = startZ; z >= 0 && z < size; z += stepZ, fx += slopeX) {
						int x = Math.round(fx);
						if (x < 0 || x >= size) {
							castY = Math.max(-128.0F, castY - drop);
							continue;
						}
						int idx = z * size + x;
						float h = hGrid[idx];
						sGrid[idx] = Float.isNaN(h) ? castY : Math.max(h - 0.35F, castY);
						if (!Float.isNaN(h)) {
							castY = Math.max(castY, h);
						}
						castY = Math.max(-128.0F, castY - drop);
					}
				}
			}
		}

		// Pack into toroidal RGBA16_UNORM layout.
		short[] pixels = work.pixels;
		int mask = size - 1;
		for (int lzIdx = 0; lzIdx < size; lzIdx++) {
			int wz = centerZ - half + lzIdx;
			int tz = (wz & mask) * size;
			int row = lzIdx * size;
			for (int lxIdx = 0; lxIdx < size; lxIdx++) {
				int wx = centerX - half + lxIdx;
				int src = row + lxIdx;
				int dst = (tz + (wx & mask)) * 4;
				float h = hGrid[src];
				pixels[dst] = Float.isNaN(h) ? 0 : encodeY(h);
				pixels[dst + 1] = encodeY(sGrid[src]);
				pixels[dst + 2] = (short) Math.clamp(Math.round(aoGrid[src] * 65535.0F), 0, 65535);
				pixels[dst + 3] = cGrid[src];
			}
		}
		return new Data(started, size, pixels);
	}

	private static short encodeY(float y) {
		return (short) Math.clamp(Math.round((y + 128.0F) / 640.0F * 65534.0F) + 1, 1, 65535);
	}

	private static void createTexture(int size) {
		if (texture != null) {
			view.close();
			texture.close();
		}
		texture = RenderSystem.getDevice().createTexture("Candela far field",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA16_UNORM, size, size, 1, 1);
		view = RenderSystem.getDevice().createTextureView(texture);
		currentSize = size;
		ByteBuffer zero = MemoryUtil.memCalloc(size * size * 8);
		try {
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, zero, 0, 0, 0, 0, size, size);
		} finally {
			MemoryUtil.memFree(zero);
		}
	}

	private static void upload(Data data) {
		if (texture == null || currentSize != data.size) {
			createTexture(data.size);
		}
		ByteBuffer buffer = MemoryUtil.memAlloc(data.pixels.length * 2);
		try {
			buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(data.pixels);
			buffer.limit(data.pixels.length * 2);
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, buffer, 0, 0, 0, 0, data.size, data.size);
		} finally {
			MemoryUtil.memFree(buffer);
		}
		hasValidField = true;
	}
}
