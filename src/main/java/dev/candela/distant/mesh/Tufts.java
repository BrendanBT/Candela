package dev.candela.distant.mesh;

import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.Material;
import dev.candela.distant.span.Span;
import java.nio.ByteBuffer;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** Crossed quads of grass on distant turf. */
final class Tufts {
	private static final int CELLS = SpanMesher.CELLS;
	private final Grid grid;
	private final int level;
	private final int step;
	private final int tileX;
	private final int tileZ;
	private @Nullable ByteBuffer out;
	int highest = Integer.MIN_VALUE;
	int lowest = Integer.MAX_VALUE;

	Tufts(Grid grid, int level, int tileX, int tileZ) {
		this.grid = grid;
		this.level = level;
		this.step = 1 << level;
		this.tileX = tileX;
		this.tileZ = tileZ;
	}

	@Nullable ByteBuffer build() {
		for (int z = 0; z < CELLS; z++) {
			for (int x = 0; x < CELLS; x++) {
				int i = Grid.index(x, z);
				int count = this.grid.count(i);
				if (count > 0 && Span.material(this.grid.span(i, count - 1)) == Material.GRASS) {
					this.tuft(x, z, this.grid.span(i, count - 1), this.grid.plants(i));
				}
			}
		}
		return this.out == null ? null : this.out.flip();
	}

	void free() {
		if (this.out != null) {
			MemoryUtil.memFree(this.out);
		}
	}

	private void tuft(int x, int z, long span, byte plants) {
		int wx = this.tileX * CELLS + x;
		int wz = this.tileZ * CELLS + z;
		int hash = mix32(wx, wz);
		boolean tall = (plants & ChunkData.TALL_PLANT) != 0;
		if (plants != 0) {
			// Every other plant: at this distance that looks the same and costs half.
			if ((hash & 7) >= 4) {
				return;
			}
		} else if (clump(wx * this.step, wz * this.step) <= 0.42F || (hash & 255) >= 40) {
			return;
		}
		float cx = (x + 0.5F + (((hash >>> 8) & 15) / 15.0F - 0.5F) * 0.44F) * this.step;
		float cz = (z + 0.5F + (((hash >>> 12) & 15) / 15.0F - 0.5F) * 0.44F) * this.step;
		float r = this.level == 0 ? 0.45F : 0.62F;
		float variation = 0.88F + (((hash >>> 16) & 15) / 15.0F) * 0.24F;
		float blocks = (tall ? 1.25F : this.level == 0 ? 0.85F : 1.0F) * variation;
		int variant = tall || ((hash >>> 20) & 7) == 0 ? 1 : 0;
		int packed = Math.clamp(Math.round(blocks * 32.0F), 1, 255) << 3 | variant << 2;
		int x0 = Math.round((cx - r) * 16.0F);
		int x1 = Math.round((cx + r) * 16.0F);
		int z0 = Math.round((cz - r) * 16.0F);
		int z1 = Math.round((cz + r) * 16.0F);
		int y = Span.top(span) * 8;
		this.lowest = Math.min(this.lowest, y);
		this.highest = Math.max(this.highest, y + 12);
		int color = Span.color(span) & Paint.TOP_MASK;
		this.quad(x0, y * 2, z0, x1, z1, packed, color);
		this.quad(x0, y * 2, z1, x1, z0, packed, color);
	}

	private void quad(int x0, int y16, int z0, int x1, int z1, int packed, int color) {
		if (this.out == null) {
			this.out = MemoryUtil.memAlloc(32 * 1024);
		} else if (this.out.remaining() < SpanMesher.QUAD_BYTES) {
			this.out = MemoryUtil.memRealloc(this.out, this.out.capacity() * 2);
			this.out.limit(this.out.capacity());
		}
		this.vertex(x0, y16, z0, packed, color);
		this.vertex(x0, y16, z0, 2 | packed, color);
		this.vertex(x1, y16, z1, 3 | packed, color);
		this.vertex(x1, y16, z1, 1 | packed, color);
	}

	private void vertex(int x16, int y16, int z16, int w, int color) {
		this.out.putShort((short) x16).putShort((short) y16).putShort((short) z16).putShort((short) w)
			.put((byte) (color >> 16)).put((byte) (color >> 8)).put((byte) color).put((byte) 255);
	}

	private static int mix32(int x, int z) {
		int h = x * 0x1f1f1f1f ^ z * 0x7f4a7c15;
		h = (h ^ (h >>> 16)) * 0x45d9f3b;
		h = (h ^ (h >>> 16)) * 0x45d9f3b;
		return h ^ (h >>> 16);
	}

	private static float clump(int wx, int wz) {
		float u = wx / 16.0F;
		float v = wz / 16.0F;
		int ix = Mth.floor(u);
		int iz = Mth.floor(v);
		float fx = u - ix;
		float fz = v - iz;
		fx *= fx * (3.0F - 2.0F * fx);
		fz *= fz * (3.0F - 2.0F * fz);
		float a = (mix32(ix, iz) >>> 8) / 16777216.0F;
		float b = (mix32(ix + 1, iz) >>> 8) / 16777216.0F;
		float c = (mix32(ix, iz + 1) >>> 8) / 16777216.0F;
		float d = (mix32(ix + 1, iz + 1) >>> 8) / 16777216.0F;
		return Mth.lerp(fz, Mth.lerp(fx, a, b), Mth.lerp(fx, c, d));
	}
}
