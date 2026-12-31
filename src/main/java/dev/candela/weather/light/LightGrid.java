package dev.candela.weather.light;

/**
 * The size of a light volume: {@code side x side} columns of {@code cell} blocks, {@code levels} boxes of
 * {@code step} blocks from {@code baseY}. Its texture holds the levels as tiles, {@code tiles} across.
 */
public record LightGrid(int side, int cell, int levels, int step, int baseY, int tiles) {
	/** 3 km of 24 block columns: 2 MB a keyframe. */
	public static final LightGrid HIGH = new LightGrid(128, 24, 32, 16, 64, 8);
	/** The span map's own 12 block cells and twice the levels: 16 MB a keyframe. */
	public static final LightGrid EXTREME = new LightGrid(256, 12, 64, 8, 64, 8);
	/** Bytes a box: sun share, density, sky share, spare. */
	public static final int BYTES = 4;

	public int span() {
		return side * cell;
	}

	public int slice() {
		return side * side * BYTES;
	}

	public int bytes() {
		return slice() * levels;
	}

	public int width() {
		return side * tiles;
	}

	public int height() {
		return side * ((levels + tiles - 1) / tiles);
	}

	/** The west or north edge of a window around a place, on the grid. */
	public int origin(double centre) {
		return (int) Math.floor(centre / cell) * cell - span() / 2;
	}

	/** World height of a level's middle. */
	public double middle(int level) {
		return baseY + (level + 0.5) * step;
	}
}
