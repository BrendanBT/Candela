package dev.candela.distant.span;

/**
 * One run of blocks of a column, packed into 64 bits. From the low end: bottom 12, top 12 (exclusive, both offset by
 * 2048), top colour 16 (RGB565), side colour index 8 (per-chunk palette, 0 for none), material 4, sky light 4, block
 * light 4, coverage 4 (15 is the whole cell).
 */
public final class Span {
	private static final int OFFSET = 2048;
	public static final int FULL = 15;
	/** A quarter of a cell: a single trunk in a 2x2 cell. */
	public static final int QUARTER = 4;

	private Span() {
	}

	public static long of(int bottom, int top, int color, int side, Material material, int sky, int block, int coverage) {
		return (long) (bottom + OFFSET) | (long) (top + OFFSET) << 12 | (long) to565(color) << 24 | (long) side << 40
			| (long) material.ordinal() << 48 | (long) sky << 52 | (long) block << 56 | (long) coverage << 60;
	}

	public static int bottom(long span) {
		return (int) (span & 0xFFF) - OFFSET;
	}

	public static int top(long span) {
		return (int) (span >>> 12 & 0xFFF) - OFFSET;
	}

	public static int color(long span) {
		int packed = (int) (span >>> 24 & 0xFFFF);
		int red = packed >> 11;
		int green = packed >> 5 & 63;
		int blue = packed & 31;
		return (red << 3 | red >> 2) << 16 | (green << 2 | green >> 4) << 8 | blue << 3 | blue >> 2;
	}

	public static int side(long span) {
		return (int) (span >>> 40 & 255);
	}

	public static Material material(long span) {
		return Material.VALUES[(int) (span >>> 48 & 15)];
	}

	public static int sky(long span) {
		return (int) (span >>> 52 & 15);
	}

	public static int block(long span) {
		return (int) (span >>> 56 & 15);
	}

	public static int coverage(long span) {
		return (int) (span >>> 60 & 15);
	}

	public static long withBottom(long span, int bottom) {
		return span & ~0xFFFL | bottom + OFFSET;
	}

	public static long withSide(long span, int side) {
		return span & ~(255L << 40) | (long) side << 40;
	}

	private static int to565(int color) {
		return (color >> 19 & 31) << 11 | (color >> 10 & 63) << 5 | color >> 3 & 31;
	}
}
