package dev.candela.distant;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Settings;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * The hand-over between distant land and real chunks: one texel per chunk, kept up to date on a worker thread. See
 * {@link MaskPixels} for what the channels hold.
 */
public final class ChunkMask {
	private static final long UPDATE_NANOS = 50_000_000L;
	/** Moving further than this between two updates is a jump, after which the old texels mean nothing. */
	private static final int JUMP = 2;

	private record Built(MaskPixels state, int size, byte[] pixels) {
	}

	/** Test aid: distant pixels within this many chunks of the camera are painted, 0 for none. */
	public static int tint;

	private static final DrawnChunks DRAWN = new DrawnChunks();
	/** Replaced as a whole on reset, so that a job still running cannot touch the next one's memory. */
	private static MaskPixels state = new MaskPixels();
	private static @Nullable GpuTexture texture;
	private static @Nullable GpuTextureView view;
	private static volatile @Nullable Built next;
	private static volatile boolean pending;
	private static boolean ready;
	private static long lastUpdate;
	private static int centerX;
	private static int centerZ;

	private ChunkMask() {
	}

	public static String report() {
		return DRAWN.report();
	}

	static boolean ready() {
		return ready;
	}

	static GpuTextureView view() {
		if (view == null) {
			create(2);
		}
		return view;
	}

	/** xy: camera in mask texels, z: mask size, w: 1 while distant land is drawn. */
	static float[] uniform(Vec3 camera, boolean active) {
		if (!active || texture == null) {
			return new float[] {0.0F, 0.0F, 1.0F, 0.0F};
		}
		int size = texture.getWidth(0);
		return new float[] {(float) Mth.positiveModulo(camera.x / 16.0, size), (float) Mth.positiveModulo(camera.z / 16.0, size), size, 1.0F};
	}

	static float tintRadius() {
		return tint;
	}

	static void clear() {
		ready = false;
		state = new MaskPixels();
		next = null;
		DRAWN.clear();
	}

	/** Called once per frame, outside any render pass. */
	static void update(FarStore store, ClientLevel level, Vec3 camera, FrustumIntersection frustum) {
		int x = SectionPos.blockToSectionCoord(Mth.floor(camera.x));
		int z = SectionPos.blockToSectionCoord(Mth.floor(camera.z));
		boolean jumped = Math.max(Math.abs(x - centerX), Math.abs(z - centerZ)) > JUMP;
		centerX = x;
		centerZ = z;
		if (jumped && ready) {
			// Until the new one is made, distant land shows everywhere: better a moment too much than a hole.
			int size = texture.getWidth(0);
			state = new MaskPixels();
			next = null;
			upload(size, new byte[size * size * MaskPixels.BYTES]);
			lastUpdate = 0L;
		}
		Built built = next;
		if (built != null) {
			next = null;
			if (built.state == state) {
				upload(built.size, built.pixels);
				ready = true;
			}
		}
		// A finished mask is uploaded before the next job may write over its pixels. pending must be read first.
		long now = System.nanoTime();
		if (!pending && next == null && now - lastUpdate > UPDATE_NANOS) {
			lastUpdate = now;
			schedule(store, level, camera, frustum);
		}
	}

	private static void schedule(FarStore store, ClientLevel level, Vec3 camera, FrustumIntersection frustum) {
		int distance = Settings.distantChunks();
		int size = Mth.smallestEncompassingPowerOfTwo(2 * distance + 2);
		MaskPixels job = state;
		job.resize(size);
		int render = Minecraft.getInstance().options.getEffectiveRenderDistance();
		int near = Math.min(render + 1, size / 2 - 1);
		DRAWN.begin(centerX, centerZ, near, camera, frustum);
		for (int z = centerZ - near; z <= centerZ + near; z++) {
			for (int x = centerX - near; x <= centerX + near; x++) {
				LevelChunk chunk = level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
				int i = (z & size - 1) * size + (x & size - 1);
				DrawnChunks.State drawn = chunk == null ? DrawnChunks.State.NO : DRAWN.state(chunk);
				job.real[i] = drawn != DrawnChunks.State.NO;
				job.land[i] = drawn == DrawnChunks.State.LAND;
			}
		}
		int x = centerX;
		int z = centerZ;
		pending = true;
		Util.backgroundExecutor().execute(() -> {
			try {
				byte[] pixels = job.compute(store, distance, render - 1, x, z);
				if (pixels != null) {
					next = new Built(job, size, pixels);
				}
			} finally {
				pending = false;
			}
		});
	}

	private static void create(int size) {
		if (texture != null) {
			view.close();
			texture.close();
		}
		texture = RenderSystem.getDevice().createTexture("Candela far mask",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, size, size, 1, 1);
		view = RenderSystem.getDevice().createTextureView(texture);
	}

	private static void upload(int size, byte[] pixels) {
		if (texture == null || texture.getWidth(0) != size) {
			create(size);
		}
		ByteBuffer buffer = MemoryUtil.memAlloc(pixels.length);
		try {
			buffer.put(pixels).flip();
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, buffer, 0, 0, 0, 0, size, size);
		} finally {
			MemoryUtil.memFree(buffer);
		}
	}
}
