package dev.candela.weather.cloud;

import dev.candela.weather.WeatherNoise;
import java.util.Arrays;
import java.util.stream.IntStream;

/**
 * Which cells of a deck hold cloud, and at which heights. Shapes are fields over the wind's frame, so they drift with it,
 * and they change with game time as groups form, build and break apart. A pure function: nothing is stored. Any thread.
 */
public final class CloudPattern {
	/** Blocks in one height step. */
	public static final int STEP = 4;
	/** The bit of a column's mask that lies at the deck's base; lower bits hang below it. */
	public static final int FLOOR = 4;
	/** Blocks per cell of the low deck's far grid. */
	public static final int BASE_CELL = 12;

	/** The weather at a world position in blocks, all 0..1. Cover is the low deck's. */
	public interface Sky {
		float cover(double x, double z);

		float type(double x, double z);

		float density(double x, double z);

		default float precipitation(double x, double z) {
			return 0;
		}

		default float mid(double x, double z) {
			return 0;
		}

		default float high(double x, double z) {
			return 0;
		}
	}

	/**
	 * Which cells to build: a circle of {@code radius} cells around (originX, originZ), in cells of {@code cell} blocks. Base
	 * cells within {@code near} of (hubX, hubZ) belong to the fine grid if {@code fine}, and to it alone.
	 */
	public record Area(int originX, int originZ, int radius, int cell, int hubX, int hubZ, int near, boolean fine) {
		boolean holds(long i, long j) {
			if (near == 0) return true;
			long x = Math.floorDiv(i * cell, BASE_CELL) - hubX, z = Math.floorDiv(j * cell, BASE_CELL) - hubZ;
			return (x * x + z * z <= (long) near * near) == fine;
		}
	}

	/**
	 * A square of columns around cell (originX, originZ). A column's mask holds its filled steps; base and top are the lowest
	 * and highest cloud in blocks above the deck. Style is opacity (bits 0..2), flat (bit 3) and cover above (bits 4..5).
	 */
	public record Grid(int originX, int originZ, int radius, int cell, boolean flat, long[] mask, float[] base, float[] top,
			byte[] density, byte[] style) {
		public int side() {
			return radius * 2 + 1;
		}

		/** The index of a cell relative to the origin, or -1 outside. */
		public int index(int dx, int dz) {
			if (Math.abs(dx) > radius || Math.abs(dz) > radius) return -1;
			return (dz + radius) * side() + dx + radius;
		}

		public boolean filled(int index) {
			return index >= 0 && mask[index] != 0;
		}

		public boolean sameAs(Grid other) {
			return other != null && originX == other.originX && originZ == other.originZ && radius == other.radius && cell == other.cell
				&& flat == other.flat && Arrays.equals(mask, other.mask) && Arrays.equals(density, other.density)
				&& Arrays.equals(style, other.style);
		}
	}

	private CloudPattern() {
	}

	/** The low deck at High quality, time zero, wind towards +X. */
	public static Grid build(CloudLayer layer, long seed, Sky sky, double offsetX, double offsetZ, int originX, int originZ, int radius,
			boolean flat) {
		Area area = new Area(originX, originZ, radius, BASE_CELL, 0, 0, 0, false);
		return build(layer, CloudQuality.HIGH, seed, sky, offsetX, offsetZ, 0, area, flat, 0);
	}

	/**
	 * @param offsetX how far the wind has carried the deck, in blocks
	 * @param time    game time in ticks
	 * @param angle   the deck's usual wind direction, which streaks and rows follow
	 * @param only    for tests: these kinds alone, whatever the weather; none (or null) for the weather's choice
	 */
	public static Grid build(CloudLayer layer, CloudQuality quality, long seed, Sky sky, double offsetX, double offsetZ, double time,
			Area area, boolean flat, double angle, CloudKind... only) {
		int radius = area.radius(), side = radius * 2 + 1, cell = area.cell();
		long[] mask = new long[side * side];
		float[] base = new float[side * side];
		float[] top = new float[side * side];
		byte[] density = new byte[side * side];
		byte[] style = new byte[side * side];
		Arrays.fill(top, -1);
		long salted = seed + layer.salt();
		double cos = Math.cos(angle), sin = Math.sin(angle);
		double limit = (radius + 0.5) * (radius + 0.5);
		boolean forced = only != null && only.length > 0;
		CloudKind[] kinds = Arrays.stream(forced ? only : CloudKind.ALL)
			.filter(kind -> kind.layer() == layer && (forced || kind.minLevel() <= quality.level()))
			.toArray(CloudKind[]::new);
		// Rows are independent, so they are shared among the free processors.
		IntStream.rangeClosed(-radius, kinds.length > 0 ? radius : -radius - 1).parallel().forEach(dz -> {
			for (int dx = -radius; dx <= radius; dx++) {
				if (dx * dx + dz * dz > limit) continue;
				long i = (long) area.originX() + dx, j = (long) area.originZ() + dz;
				if (!area.holds(i, j)) continue;
				double px = (i + 0.5) * cell, pz = (j + 0.5) * cell;
				double x = px + offsetX, z = pz + offsetZ;
				float cover = forced ? 0 : layer == CloudLayer.LOW ? sky.cover(x, z) : layer == CloudLayer.MID ? sky.mid(x, z)
					: sky.high(x, z);
				float type = forced ? 0.5F : sky.type(x, z), rain = forced ? 0 : sky.precipitation(x, z);
				double a = px * cos + pz * sin, b = pz * cos - px * sin;
				long bits = 0;
				int opacity = -1;
				boolean sheet = true;
				for (CloudKind kind : kinds) {
					float amount = forced ? kind.when().forced() : kind.amount(cover, type, rain);
					if (amount <= 0.02F) continue;
					long own = CloudShape.column(kind, quality, salted, a, b, time, amount);
					if (own == 0) continue;
					bits |= own;
					opacity = Math.max(opacity, kind.body().opacity());
					sheet &= kind.body().flat();
				}
				if (bits == 0) continue;
				int at = (dz + radius) * side + dx + radius;
				if (layer == CloudLayer.LOW && !sheet) bits = underside(quality, salted, a, b, bits, cover, rain);
				if (flat) bits = Long.lowestOneBit(bits);
				mask[at] = bits;
				base[at] = (Long.numberOfTrailingZeros(bits) - FLOOR) * STEP;
				top[at] = flat ? base[at] : (64 - Long.numberOfLeadingZeros(bits) - FLOOR) * STEP;
				float wet = forced ? 0.3F : Math.max(sky.density(x, z), rain);
				density[at] = (byte) Math.round(Math.clamp(wet, 0, 1) * 15);
				// Light lost in the decks above: sheets shade, puffs and streaks barely.
				double above = forced || layer == CloudLayer.HIGH ? 0
					: Math.max(0, sky.high(x, z) - 0.4) * 0.6 + (layer == CloudLayer.LOW ? Math.max(0, sky.mid(x, z) - 0.3) * 1.3 : 0);
				style[at] = (byte) (opacity | (sheet ? 8 : 0) | (int) Math.round(Math.clamp(above, 0, 1) * 3) << 4);
				float closed = layer == CloudLayer.HIGH ? 0 : CloudKind.smooth(((forced ? forcedCover(kinds) : cover) - 0.6F) / 0.3F);
				if (closed > 0) mottle(salted, a, b, closed, rain, density, style, at);
			}
		});
		return new Grid(area.originX(), area.originZ(), radius, cell, flat, mask, base, top, density, style);
	}

	private static float forcedCover(CloudKind[] kinds) {
		float most = 0;
		for (CloudKind kind : kinds) most = Math.max(most, kind.when().forced());
		return most;
	}

	/**
	 * A closed deck has thicker and thinner parts, and dry ones thin almost to breaks: patches of blocks, darker where
	 * thick and fainter where thin, from two sizes of noise that line up with nothing.
	 */
	private static void mottle(long seed, double a, double b, float closed, float rain, byte[] density, byte[] style, int at) {
		double patch = 0.65 * WeatherNoise.value(seed + 23, a / 110, b / 110) + 0.35 * WeatherNoise.value(seed + 29, a / 34, b / 34);
		double thick = Math.clamp((patch - 0.5) * 2.6, -1, 1) * closed;
		int wet = density[at] & 15;
		density[at] = (byte) Math.clamp(Math.round(wet + thick * 8), 0, 15);
		int opacity = style[at] & 7;
		if (rain < 0.1F && thick < -0.25) {
			int fewer = thick < -0.6 ? 4 : 2;
			style[at] = (byte) (style[at] & ~7 | Math.max(0, opacity - fewer));
		}
	}

	/** Some regions sit a step higher; closed, wet skies hang in lumps below the base instead. */
	private static long underside(CloudQuality quality, long seed, double a, double b, long bits, float cover, float rain) {
		if (quality.level() == 0 || (bits & 1L << FLOOR) == 0) return bits;
		double closed = CloudKind.smooth((cover - 0.7F) / 0.25F);
		double wet = CloudKind.smooth((rain - 0.15F) / 0.5F);
		if (closed < 0.5 && wet < 0.5) {
			// Only columns low enough to move as a whole.
			return WeatherNoise.value(seed + 5, a / 260, b / 260) > 0.55 && bits >>> 40 == 0 ? bits << 1 : bits;
		}
		double lump = WeatherNoise.value(seed + 11, a / 60, b / 60) - 0.55;
		double ragged = WeatherNoise.value(seed + 13, a / 30, b / 30) - 0.6;
		if (lump > 0) bits |= 1L << FLOOR - 1;
		if (wet > 0.5 && ragged > 0 && lump > 0) bits |= 1L << FLOOR - 2;
		return bits;
	}
}
