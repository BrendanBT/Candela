package dev.candela.distant;

import java.util.Arrays;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/**
 * The working memory of the mask job and what it computes. One texel per chunk:
 * <ul>
 * <li>red: how close the known world's edge is, which fades land into the sky;</li>
 * <li>green: what is real there. Full: real terrain covers the chunk. Half: the outermost real chunks, where the
 * distant version stays underneath to fill gaps at the seam. Slightly less than either: real, but only air;</li>
 * <li>blue: how much of the distant version is dithered away. It rises over half a second when real terrain arrives,
 * and drops at once when real terrain goes, so there is never a hole.</li>
 * </ul>
 */
final class MaskPixels {
	static final int BYTES = 4;
	/** Land fades into the sky over this many chunks before the known world ends. */
	private static final int EDGE_FADE = 8;
	/** Chunks around the camera that never fade; the fade is whole from twice as far. */
	private static final float CLEAR = 4.0F;
	private static final float HAND_OVER_SECONDS = 0.5F;

	/** Filled on the render thread before each job. */
	boolean[] real = new boolean[0];
	boolean[] land = new boolean[0];
	private int size;
	private byte[] steps = new byte[0];
	private float[] fades = new float[0];
	private float[] hidden = new float[0];
	/** The one last handed to the renderer, and the one being written. */
	private byte[] published = new byte[0];
	private byte[] pixels = new byte[0];
	private boolean warm;
	private long updatedAt;

	void resize(int newSize) {
		if (this.size != newSize) {
			this.size = newSize;
			int texels = newSize * newSize;
			this.real = new boolean[texels];
			this.land = new boolean[texels];
			this.steps = new byte[texels];
			this.fades = new float[texels];
			this.hidden = new float[texels];
			this.published = new byte[texels * BYTES];
			this.pixels = new byte[texels * BYTES];
			this.warm = false;
		}
		Arrays.fill(this.real, false);
		Arrays.fill(this.land, false);
	}

	/** Null when nothing has changed since the last one. */
	byte @Nullable [] compute(FarStore store, int distance, int inner, int centerX, int centerZ) {
		this.spreadEdges(store, distance, centerX, centerZ);
		long now = System.nanoTime();
		float dt = this.warm ? Math.clamp((now - this.updatedAt) / 1.0e9F, 0.005F, 0.25F) : 1.0F;
		this.updatedAt = now;
		int half = this.size / 2;
		int mask = this.size - 1;
		for (int z = 0; z < this.size; z++) {
			for (int x = 0; x < this.size; x++) {
				int dx = x - half;
				int dz = z - half;
				int target = (centerZ + dz & mask) * this.size + (centerX + dx & mask);
				float linear = Math.clamp((float) (EDGE_FADE - this.steps[z * this.size + x]) / (EDGE_FADE - 1), 0.0F, 1.0F);
				// Never fade what is near: in a world still being made the unknown starts right behind the loaded chunks,
				// and even a slight fade there gives the ground the whole haze of the sky.
				float fade = Mth.smoothstep(linear) * Math.clamp((Mth.sqrt(dx * dx + dz * dz) - CLEAR) / CLEAR, 0.0F, 1.0F);
				if (this.warm && fade < this.fades[target]) {
					fade = Mth.lerp(Math.min(1.0F, dt / 1.4F), this.fades[target], fade);
				}
				this.fades[target] = fade;
				boolean covered = this.real[target] && (dx * dx + dz * dz <= inner * inner || this.surrounded(target));
				this.hidden[target] = !covered ? 0.0F : Math.min(1.0F, this.hidden[target] + dt / HAND_OVER_SECONDS);
				int kind = !this.real[target] ? 0 : covered ? this.land[target] ? 255 : 210 : this.land[target] ? 128 : 100;
				this.pixels[BYTES * target] = (byte) Math.round(fade * 255.0F);
				this.pixels[BYTES * target + 1] = (byte) kind;
				this.pixels[BYTES * target + 2] = (byte) Math.round(this.hidden[target] * 255.0F);
			}
		}
		if (this.warm && Arrays.equals(this.pixels, this.published)) {
			return null;
		}
		byte[] done = this.pixels;
		this.pixels = this.published;
		this.published = done;
		this.warm = true;
		return done;
	}

	/** Chunks to the nearest unknown one, counting diagonals as one step. */
	private void spreadEdges(FarStore store, int distance, int centerX, int centerZ) {
		int half = this.size / 2;
		int mask = this.size - 1;
		int reach = (distance - 1) * (distance - 1);
		for (int z = 0; z < this.size; z++) {
			for (int x = 0; x < this.size; x++) {
				int dx = x - half;
				int dz = z - half;
				int chunkX = centerX + dx;
				int chunkZ = centerZ + dz;
				boolean known = dx * dx + dz * dz <= reach;
				if (known && !this.real[(chunkZ & mask) * this.size + (chunkX & mask)]) {
					FarRegion region = store.existing(chunkX >> 4, chunkZ >> 4);
					known = region != null && region.hasChunk(chunkX, chunkZ);
				}
				this.steps[z * this.size + x] = (byte) (known ? EDGE_FADE : 0);
			}
		}
		int texels = this.size * this.size;
		for (int i = 0; i < texels; i++) {
			this.spread(i % this.size, i / this.size, -1);
		}
		for (int i = texels - 1; i >= 0; i--) {
			this.spread(i % this.size, i / this.size, 1);
		}
	}

	private void spread(int x, int z, int side) {
		int best = this.steps[z * this.size + x];
		if (x + side >= 0 && x + side < this.size) {
			best = Math.min(best, this.steps[z * this.size + x + side] + 1);
		}
		if (z + side >= 0 && z + side < this.size) {
			for (int dx = -1; dx <= 1; dx++) {
				if (x + dx >= 0 && x + dx < this.size) {
					best = Math.min(best, this.steps[(z + side) * this.size + x + dx] + 1);
				}
			}
		}
		this.steps[z * this.size + x] = (byte) best;
	}

	private boolean surrounded(int index) {
		int x = index % this.size;
		int row = index - x;
		int texels = this.size * this.size;
		return this.real[row + (x + 1 & this.size - 1)] && this.real[row + (x - 1 & this.size - 1)]
			&& this.real[index + this.size & texels - 1] && this.real[index - this.size & texels - 1];
	}
}
