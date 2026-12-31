package dev.candela.weather.falls;

/**
 * The falling water of one 16-block section, one bit a block (index y, z, x), and for the lowest block of each run what
 * is under it. Never changed once handed to the grouping.
 */
public final class FallMask {
	public final int x, y, z;
	public final long[] falling = new long[64];
	public final long[] onWater = new long[64];
	public final long[] onRock = new long[64];

	public FallMask(int sectionX, int sectionY, int sectionZ) {
		this.x = sectionX;
		this.y = sectionY;
		this.z = sectionZ;
	}

	public static void set(long[] bits, int x, int y, int z) {
		int i = y << 8 | z << 4 | x;
		bits[i >> 6] |= 1L << (i & 63);
	}

	public static boolean get(long[] bits, int i) {
		return (bits[i >> 6] >>> (i & 63) & 1L) != 0L;
	}

	public boolean sameAs(FallMask other) {
		return java.util.Arrays.equals(this.falling, other.falling) && java.util.Arrays.equals(this.onWater, other.onWater)
			&& java.util.Arrays.equals(this.onRock, other.onRock);
	}
}
