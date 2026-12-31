package dev.candela.distant.mesh;

import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** The growing native buffer of a tile's quads. Heights are in eighths of a block. */
final class QuadBuffer {
	static final int UP = 0;
	static final int NORTH = 1;
	static final int SOUTH = 2;
	static final int WEST = 3;
	static final int EAST = 4;
	static final int DOWN = 5;

	private ByteBuffer out = MemoryUtil.memAlloc(64 * 1024);
	int lowest = Integer.MAX_VALUE;
	int highest = Integer.MIN_VALUE;

	/** A flat face from x0, z0 to x1, z1, facing up or down. */
	void flat(int direction, int color, int detail, int y, int x0, int z0, int x1, int z1) {
		if (direction == UP) {
			this.quad(direction, color, detail, x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0);
		} else {
			this.quad(direction, color, detail, x0, y, z1, x0, y, z0, x1, y, z0, x1, y, z1);
		}
	}

	/** A wall in the given plane, from a to b along it. */
	void wall(int direction, int color, int a, int b, int plane, int top, int bottom) {
		switch (direction) {
			case NORTH -> this.quad(direction, color, 255, b, top, plane, b, bottom, plane, a, bottom, plane, a, top, plane);
			case SOUTH -> this.quad(direction, color, 255, a, top, plane, a, bottom, plane, b, bottom, plane, b, top, plane);
			case WEST -> this.quad(direction, color, 255, plane, top, a, plane, bottom, a, plane, bottom, b, plane, top, b);
			default -> this.quad(direction, color, 255, plane, top, b, plane, bottom, b, plane, bottom, a, plane, top, a);
		}
	}

	private void quad(int direction, int color, int detail, int... corners) {
		if (this.out.remaining() < SpanMesher.QUAD_BYTES) {
			this.out = MemoryUtil.memRealloc(this.out, this.out.capacity() * 2);
			this.out.limit(this.out.capacity());
		}
		for (int i = 0; i < 12; i += 3) {
			this.lowest = Math.min(this.lowest, corners[i + 1]);
			this.highest = Math.max(this.highest, corners[i + 1]);
			this.out.putShort((short) corners[i]).putShort((short) corners[i + 1]).putShort((short) corners[i + 2]).putShort((short) direction)
				.put((byte) (color >> 16)).put((byte) (color >> 8)).put((byte) color).put((byte) detail);
		}
	}

	/** Hands the buffer over, or frees it and returns null if nothing was written. */
	@Nullable ByteBuffer finish() {
		if (this.out.position() == 0) {
			this.free();
			return null;
		}
		return this.out.flip();
	}

	void free() {
		MemoryUtil.memFree(this.out);
	}
}
