package dev.candela.weather;

import dev.candela.weather.model.ClimateRows;

/** The climate tiles at one moment, safe to read from any thread. Positions are in world blocks. */
public final class ClimateSnapshot {
	static final int TEMPERATURE = 0;
	static final int DOWNFALL = 1;
	static final int WATER = 2;
	static final int HEIGHT = 3;
	static final int SLOPE_X = 4;
	static final int SLOPE_Z = 5;
	static final int KNOWN = 6;
	/** 0..1: how far a newly probed tile has faded into the climate. */
	static final int AGE = 7;
	static final int FIELDS = 8;

	/** What unprobed land reads as: a mild, flat, dry-footed plain at sea level. */
	public static final float NEUTRAL_TEMPERATURE = 0.8F;
	public static final float NEUTRAL_DOWNFALL = 0.4F;
	public static final float NEUTRAL_WATER = 0;
	public static final float NEUTRAL_HEIGHT = 63;
	private static final float[] NEUTRAL = {NEUTRAL_TEMPERATURE, NEUTRAL_DOWNFALL, NEUTRAL_WATER, NEUTRAL_HEIGHT, 0, 0, 0, 1};

	private final int originX;
	private final int originZ;
	private final int side;
	private final float[][] fields;
	/** Each tile's climate row, -1 where unknown; null where the measured climate is not used. */
	private final byte[] rows;
	/** The climate of each tile, mixed when first asked for. */
	private volatile float[] mixed;
	/** Tiles to a side of each of the two box blurs: together about 1500 blocks of blending. */
	private static final int BLUR = 5;
	/** The same for the sky's temperature and damp, over which cloud base must hardly slope, and for the ground's. */
	private static final int AIR_BLUR = 22;
	private static final int GROUND_BLUR = 2;
	/** Tiles to each side over which a dry border is spread: a ramp of about 300 blocks. */
	private static final int DRY_BLUR = 2;
	/** Tiles from unknown land at which a tile's climate is wholly its own. */
	private static final float FADE = 6;

	/** Takes over the arrays: the caller must not write to them again. */
	ClimateSnapshot(int originX, int originZ, int side, float[][] fields, byte[] rows) {
		this.rows = rows;
		this.side = side;
		this.originX = originX;
		this.originZ = originZ;
		this.fields = fields;
	}

	public float temperature(double x, double z) {
		return sample(TEMPERATURE, x, z);
	}

	public float downfall(double x, double z) {
		return sample(DOWNFALL, x, z);
	}

	public float water(double x, double z) {
		return sample(WATER, x, z);
	}

	public float height(double x, double z) {
		return sample(HEIGHT, x, z);
	}

	/** Rise in blocks per block towards +X. */
	public float slopeX(double x, double z) {
		return sample(SLOPE_X, x, z);
	}

	/** Rise in blocks per block towards +Z. */
	public float slopeZ(double x, double z) {
		return sample(SLOPE_Z, x, z);
	}

	/** 0..1: how much of the tiles here has been probed. */
	public float known(double x, double z) {
		return sample(KNOWN, x, z);
	}

	/** Fills the {@link ClimateRows#VALUES} of the climate here; false where the measured climate is not used. */
	public boolean climate(double x, double z, float[] out) {
		if (rows == null) return false;
		float[] tiles = mixed;
		if (tiles == null) mixed = tiles = mix();
		double u = x / ClimateTiles.TILE - 0.5;
		double v = z / ClimateTiles.TILE - 0.5;
		int column = (int) Math.floor(u);
		int row = (int) Math.floor(v);
		float fx = (float) (u - column);
		float fz = (float) (v - row);
		column = Math.clamp(column - originX, 0, side - 2);
		row = Math.clamp(row - originZ, 0, side - 2);
		int at = (row * side + column) * ClimateRows.VALUES, down = at + side * ClimateRows.VALUES;
		for (int i = 0; i < ClimateRows.VALUES; i++) {
			float near = tiles[at + i] * (1 - fx) + tiles[at + ClimateRows.VALUES + i] * fx;
			float far = tiles[down + i] * (1 - fx) + tiles[down + ClimateRows.VALUES + i] * fx;
			out[i] = near * (1 - fz) + far * fz;
		}
		return true;
	}

	/** Every tile's climate: unknown land is plains, and the sky's values are blurred, the ground's are not. */
	private float[] mix() {
		int values = ClimateRows.VALUES;
		float[] tiles = new float[side * side * values];
		float[] plains = new float[values];
		ClimateRows.copy(ClimateRows.PLAINS, plains, 0);
		float[] trusted = trusted();
		for (int tile = 0; tile < side * side; tile++) {
			float trust = trusted[tile];
			if (trust > 0) ClimateRows.copy(rows[tile], tiles, tile * values);
			for (int i = 0; i < values; i++) {
				int at = tile * values + i;
				tiles[at] = plains[i] + (tiles[at] - plains[i]) * trust;
			}
		}
		float[] line = new float[side];
		ClimateRows.mix(tiles, side * side, (numbers, from, stride, wide) -> {
			for (int pass = 0; pass < 2; pass++) {
				int reach = wide ? AIR_BLUR : GROUND_BLUR;
				for (int row = 0; row < side; row++) blur(numbers, row * side * stride + from, stride, line, reach);
				for (int column = 0; column < side; column++) blur(numbers, column * stride + from, side * stride, line, reach);
			}
		});
		for (int i = ClimateRows.COVER; i < values; i++) {
			if (i >= ClimateRows.SKY_END && i < ClimateRows.AIR_D0 && i != ClimateRows.CLEAR && i != ClimateRows.OVERCAST) {
				continue;
			}
			for (int pass = 0; pass < 2; pass++) {
				for (int row = 0; row < side; row++) blur(tiles, row * side * values + i, values, line, BLUR);
				for (int column = 0; column < side; column++) blur(tiles, column * values + i, side * values, line, BLUR);
			}
		}
		for (int row = 0; row < side; row++) blur(tiles, row * side * values + ClimateRows.RAINS, values, line, DRY_BLUR);
		for (int column = 0; column < side; column++) blur(tiles, column * values + ClimateRows.RAINS, side * values, line, DRY_BLUR);
		return tiles;
	}

	/** How far each tile's own climate counts, rising from 0 at unknown land: two sweeps of a distance transform. */
	private float[] trusted() {
		float[] trust = new float[side * side];
		for (int tile = 0; tile < side * side; tile++) trust[tile] = rows[tile] < 0 ? 0 : fields[KNOWN][tile] * fields[AGE][tile];
		for (int sweep = 0; sweep < 2; sweep++) {
			int step = sweep == 0 ? 1 : -1;
			for (int n = 0; n < side * side; n++) {
				int tile = sweep == 0 ? n : side * side - 1 - n;
				int column = tile % side, row = tile / side;
				for (int near = -1; near <= 1; near++) {
					int x = column + near, z = row - step;
					if (x < 0 || x >= side || z < 0 || z >= side) continue;
					trust[tile] = Math.min(trust[tile], trust[z * side + x] + 1 / FADE);
				}
				if (column - step >= 0 && column - step < side) {
					trust[tile] = Math.min(trust[tile], trust[tile - step] + 1 / FADE);
				}
			}
		}
		return trust;
	}

	/** A running-sum box blur of one line, its ends held. */
	private void blur(float[] tiles, int from, int stride, float[] line, int reach) {
		for (int i = 0; i < side; i++) line[i] = tiles[from + i * stride];
		float sum = 0;
		for (int i = -reach; i <= reach; i++) sum += line[Math.clamp(i, 0, side - 1)];
		for (int i = 0; i < side; i++) {
			tiles[from + i * stride] = sum / (2 * reach + 1);
			sum += line[Math.min(i + reach + 1, side - 1)] - line[Math.max(i - reach, 0)];
		}
	}

	/** Bilinear between tile centres. */
	private float sample(int field, double x, double z) {
		double u = x / ClimateTiles.TILE - 0.5;
		double v = z / ClimateTiles.TILE - 0.5;
		int column = (int) Math.floor(u);
		int row = (int) Math.floor(v);
		float fx = (float) (u - column);
		float fz = (float) (v - row);
		column -= originX;
		row -= originZ;
		float near = at(field, column, row) * (1 - fx) + at(field, column + 1, row) * fx;
		float far = at(field, column, row + 1) * (1 - fx) + at(field, column + 1, row + 1) * fx;
		return near * (1 - fz) + far * fz;
	}

	private float at(int field, int column, int row) {
		if (column < 0 || column >= side || row < 0 || row >= side) return NEUTRAL[field];
		return fields[field][row * side + column];
	}
}
