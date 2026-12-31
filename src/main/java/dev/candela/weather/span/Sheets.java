package dev.candela.weather.span;

import dev.candela.weather.Steering;
import dev.candela.weather.WeatherNoise;
import dev.candela.weather.WindLayer;
import dev.candela.weather.model.CloudWater;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.Curves;
import dev.candela.weather.model.Front;
import dev.candela.weather.model.Heights;
import dev.candela.weather.model.Kind;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Sources;
import dev.candela.weather.model.Water;

/**
 * The layer clouds: low, middle and high wherever that level is humid enough or a front brings it. Low and middle cloud
 * that turns over stands in {@link Heaps}, the rest of it lies as an even sheet; rain closes an even sheet over the heaps.
 */
final class Sheets {
	private static final double FIXED = Math.PI / 12;
	private static final WindLayer[] LAYERS = WindLayer.values();

	private final Sources sources;
	private final double[] driftX = new double[LAYERS.length];
	private final double[] driftZ = new double[LAYERS.length];
	private Moment moment;
	/** The low layer's water over its drop size: 1 before it has rained. Found once a keyframe. */
	private double lowWater = 1;
	/** {@link Water#capacity} every half degree from -70 to 50, for the many columns. */
	private static final double[] CAPACITY = new double[241];

	static {
		for (int i = 0; i < CAPACITY.length; i++) CAPACITY[i] = Water.capacity(i * 0.5 - 70);
	}
	private double alongX;
	private double alongZ;
	/** One cursor per noise, so each keeps its place along the row. */
	private final NoiseCursor[] cursors = new NoiseCursor[48];
	private final Heaps heaps = new Heaps();
	/** Read once the cells are stamped, before any sheet. */
	final CumulusShare cumulus = new CumulusShare();

	Sheets(Sources sources) {
		this.sources = sources;
		for (int i = 0; i < cursors.length; i++) cursors[i] = new NoiseCursor();
	}

	void prepare(Moment moment, double stretchAngle, Front front) {
		this.moment = moment;
		lowWater = held(front);
		for (WindLayer layer : LAYERS) {
			driftX[layer.ordinal()] = sources.wind().offsetX(layer, moment.gameTime());
			driftZ[layer.ordinal()] = sources.wind().offsetZ(layer, moment.gameTime());
		}
		alongX = StrictMath.cos(stretchAngle);
		alongZ = StrictMath.sin(stretchAngle);
	}

	/** Rain empties the low layer; a storm's rising air keeps it filled. */
	private double held(Front front) {
		double updraft = 0.4 + 0.5 * moment.thunder();
		CloudWater water = new CloudWater();
		// The simulation's rain has no switch times: a sheet that rains has been at it for a while.
		if (sources.deciding()) return water.sheet(3000, 0, updraft, 1).opticalDepth;
		if (!front.known) return water.sheet(moment.rain() > 0 ? 3000 : 0, 0, updraft, moment.rain()).opticalDepth;
		long wet = front.ended - front.began;
		return water.sheet(wet, wet > 0 ? moment.gameTime() - front.ended : 0, updraft, 1).opticalDepth;
	}

	private static double capacity(double temperature) {
		double at = Math.clamp((temperature + 70) * 2, 0, CAPACITY.length - 1.001);
		int i = (int) at;
		return CAPACITY[i] + (CAPACITY[i + 1] - CAPACITY[i]) * (at - i);
	}

	/**
	 * Optical depth of a layer of cloud from its own base temperature and depth in blocks: the water of
	 * {@link Water#inCloud} half way up, without the little that dry air mixes away in so shallow a layer.
	 */
	private static double depth(ColumnField field, double base, double thickness, double filled) {
		double half = Math.max(Water.MIXED_UP, 0.5 * (Heights.metres(base + thickness) - Heights.metres(base)));
		double warm = field.temperature(base);
		double condensed = (capacity(warm) - capacity(warm - 0.006 * half)) * (1 - half / 1800);
		return Water.extinction(filled * condensed, 1) * thickness;
	}

	void add(SpanMap map, int cell, ColumnField field, double x, double z, int ground) {
		low(map, cell, field, x, z, ground);
		middle(map, cell, field, x, z, ground);
		high(map, cell, field, x, z, ground);
	}

	private void low(SpanMap map, int cell, ColumnField field, double x, double z, int ground) {
		double rain = field.get(ColumnField.RAIN), thunder = field.get(ColumnField.THUNDER);
		double front = field.get(ColumnField.FRONT_LOW);
		double given = field.get(ColumnField.LOW_COVER);
		// The cumulus round about have taken their share of the low cover: the sheet and heaps make up the rest.
		if (given >= 0) {
			double taken = cumulus.at(cell);
			given = taken >= 0.999 ? 0 : Math.max(0, (given - taken) / (1 - taken));
		}
		double humid = given < 0 ? 0.85 * Curves.smooth(6, 1.2, field.get(ColumnField.CAP_SPREAD)) : Math.max(0, given);
		double cover = Math.max(Math.max(humid, front), Curves.smooth(0, 0.6, rain));
		double upslope = field.get(ColumnField.UPSLOPE), shadow = field.get(ColumnField.SHADOW);
		cover += 0.35 * upslope * (1 - cover) * Curves.smooth(9, 3, field.get(ColumnField.CAP_SPREAD));
		// The lee breaks up even under a front. While it rains most of it stays: the rain share already dries the lee.
		// A rain sky stays closed there too: the lee gets thinner cloud and less rain, not holes.
		double closed = Curves.smooth(0, 0.6, rain);
		cover = Math.max(cover * (1 - 0.85 * shadow), Math.min(cover, closed));
		// No rain out of a hole: the sheet is whole wherever it rains on the ground.
		double falling = Curves.smooth(0, 0.05, field.get(ColumnField.FALL));
		cover = Math.max(cover, falling);
		double nimbus = Curves.smooth(0.45, 0.9, front);
		double still = Curves.smooth(0, 0.5, field.get(ColumnField.PRESSURE));
		// A front lifts evenly, and air under a high with no sun on it does not turn over: else heaps.
		double calm = still * (1 - Curves.smooth(0.05, 0.3, field.get(ColumnField.HEATING)));
		double turning = (1 - Curves.smooth(0.35, 0.65, calm)) * (1 - Curves.smooth(0.35, 0.65, nimbus));
		double even = even(cover, turning, rain);
		map.heap(cell, true, cover * turning);
		double upper = 0, tau = 0;
		int bottom = 0, kind = Kind.STRATOCUMULUS;
		int mask = heaped(map, cell, true, WindLayer.LOW);
		if (mask != 0) {
			double base = field.get(ColumnField.CONDENSATION) - 8 * upslope + 4 * (soft(4, WindLayer.LOW, x, z, 190) - 0.5);
			// Where the measured air saturates below a slope, the cloud lies on it whole and is not cut thin by it.
			if (given >= 0) base = Math.max(base, ground);
			upper = base + 4 * (32 - Integer.numberOfLeadingZeros(mask));
			double lower = base + 4 * Integer.numberOfTrailingZeros(mask);
			bottom = Math.max(ground, (int) lower);
			tau = Math.max(depth(field, base, upper - lower, 0.7) * lowWater * Water.CLOUD_BLOCK, SpanMap.tauOf(0.25F));
		}
		if (even > 0.02) {
			// Calm high pressure spreads the sheet wide, anything else breaks it small.
			double scale = Curves.lerp(110, 600, Math.max(still, nimbus));
			// The frayed rim alone covers a little: less is asked of the sheet. Measured by a script.
			double asked = Math.max(0, even - 0.07 * (1 - even));
			// The rim fades in with the cover, or a sheet would start as scraps all at once.
			double room = asked - noise(2, WindLayer.LOW, x, z, scale)
					+ ragged(cursors[14], asked, WindLayer.LOW, x, z, 75) * Curves.smooth(0.02, 0.12, even);
			if (even >= 0.999 || room > 0) {
				double fill = Curves.smooth(0, 0.3, Math.max(room, even - 0.999));
				double lumps = soft(3, WindLayer.LOW, x, z, 70);
				double base = field.get(ColumnField.CONDENSATION) - 8 * nimbus - 8 * upslope
						+ 4 * (soft(4, WindLayer.LOW, x, z, 190) - 0.5);
				double thickness = (6 + 14 * fill * lumps + nimbus * (32 + 28 * soft(5, WindLayer.LOW, x, z, 260)))
						* (1 + 0.5 * upslope) * (1 - 0.8 * shadow * (1 - closed));
				if (given >= 0) base = Math.max(base, ground);
				int under = Math.max(ground, (int) base);
				double sheet = depth(field, base, thickness, 0.3 + 0.7 * fill + 0.3 * nimbus) * lowWater * Water.CLOUD_BLOCK;
				// Thin, cold or lee sheets too must hide the sky while it rains from them.
				sheet = Math.max(sheet, Math.max(closed * (12 + 8 * thunder), 4 * falling));
				// Both in one span, of the sheet's kind: joined by the map, the thicker would hide the sheet from the drawing.
				bottom = mask == 0 ? under : Math.min(bottom, under);
				upper = Math.max(upper, base + thickness);
				tau = Math.max(tau, sheet);
				kind = nimbus > 0.5 ? Kind.NIMBOSTRATUS : Kind.STRATUS;
			}
		}
		if (upper > 0) map.add(cell, bottom, (int) upper, tau, kind);
	}

	/** The share left to the even sheet: with the heaps it covers the whole cover. */
	private static double even(double cover, double turning, double rain) {
		double even = turning >= 0.999 ? 0 : cover * (1 - turning) / (1 - cover * turning);
		// Until rain has saturated air of its own (sim-core task D), it adds an even sheet over the heaps.
		return Math.max(even, cover * Curves.smooth(0.02, 0.08, rain));
	}

	/** The heap steps of a cell of the layer's drifting frame, its shape left on the map for the drawing. */
	private int heaped(SpanMap map, int cell, boolean low, WindLayer layer) {
		float amount = map.heap(cell, low);
		if (amount < 0.002F) return 0;
		double a = (map.originX() + cell % map.side() + Heaps.shift(driftX[layer.ordinal()]) + 0.5) * SpanMap.CELL;
		double b = (map.originZ() + cell / map.side() + Heaps.shift(driftZ[layer.ordinal()]) + 0.5) * SpanMap.CELL;
		map.shape(cell, low, heaps.shape(low, sources.seed(), a, b, moment.gameTime()));
		return Heaps.mask(low, map.shape(cell, low), amount);
	}

	/**
	 * Writes the rain under a cell. Where the simulation decides it is {@link Column#fall} itself; under the game's one
	 * switch the showers vary it.
	 */
	void rain(SpanMap map, int cell, ColumnField field, double x, double z) {
		double fall = field.get(ColumnField.FALL);
		if (fall <= 0) return;
		if (!sources.deciding()) {
			double shower = soft(6, WindLayer.LOW, x, z, 320);
			fall *= 0.3 + 0.45 * shower * shower + 0.25 * field.get(ColumnField.THUNDER);
		}
		map.rain(cell, fall);
	}

	private void middle(SpanMap map, int cell, ColumnField field, double x, double z, int ground) {
		double front = field.get(ColumnField.FRONT_MIDDLE);
		double given = field.get(ColumnField.LOW_COVER) < 0
				? 0.75 * Curves.smooth(7, 1, field.get(ColumnField.FREE_SPREAD)) : field.get(ColumnField.MIDDLE_COVER);
		double cover = Math.max(given, 0.93 * front);
		double rain = field.get(ColumnField.RAIN);
		cover *= 1 - 0.4 * field.get(ColumnField.SHADOW) * (1 - Curves.smooth(0, 0.6, rain));
		double turning = 1 - Curves.smooth(0.35, 0.55, front);
		double even = even(cover, turning, rain);
		if (cover * turning < 0.002 && even <= 0.02) return;
		double base = field.get(ColumnField.FREE_Y) + 6 * (soft(9, WindLayer.MID, x, z, 300) - 0.5);
		if (base + 4 < ground) return;
		map.heap(cell, false, cover * turning);
		double upper = 0, tau = 0;
		int bottom = 0, kind = Kind.ALTOCUMULUS;
		int mask = heaped(map, cell, false, WindLayer.MID);
		if (mask != 0) {
			upper = base + 4 * (32 - Integer.numberOfLeadingZeros(mask));
			double lower = base + 4 * Integer.numberOfTrailingZeros(mask);
			bottom = (int) lower;
			tau = Math.max(2 * depth(field, base, upper - lower, 0.7), SpanMap.tauOf(0.25F));
		}
		if (even > 0.02) {
			boolean measured = field.get(ColumnField.LOW_COVER) >= 0;
			double room = even - noise(7, WindLayer.MID, x, z, measured ? 440 : 520)
					+ ragged(cursors[15], even, WindLayer.MID, x, z, 95) * Curves.smooth(0.02, 0.12, even);
			// A full cover leaves no gap, as in the low layer.
			if (even >= 0.999 || room > 0) {
				double fill = Curves.smooth(0, 0.25, Math.max(room, even - 0.999));
				double thickness = 8 + 12 * even;
				// Every covered cell is thick enough to be drawn, so the drawn share is the simulated one.
				double sheet = Math.max(2 * depth(field, base, thickness, 0.4 + 0.8 * fill), SpanMap.tauOf(0.25F));
				bottom = mask == 0 ? (int) base : Math.min(bottom, (int) base);
				upper = Math.max(upper, base + thickness);
				tau = Math.max(tau, sheet);
				kind = Kind.ALTOSTRATUS;
			}
		}
		if (upper > 0) map.add(cell, bottom, (int) upper, tau, kind);
	}

	private void high(SpanMap map, int cell, ColumnField field, double x, double z, int ground) {
		double front = field.get(ColumnField.FRONT_HIGH);
		double given = field.get(ColumnField.LOW_COVER) < 0
				? 0.65 * Curves.smooth(9, 0, field.get(ColumnField.JET_SPREAD)) : field.get(ColumnField.HIGH_COVER) * (2.3 - 0.5 * field.get(ColumnField.HIGH_COVER));
		double cover = Math.max(given, 0.88 * front);
		if (cover <= 0.02) return;
		boolean veil = front > 0.55;
		double u = x - driftX[WindLayer.HIGH.ordinal()] * 0.3, v = z - driftZ[WindLayer.HIGH.ordinal()] * 0.3;
		double room;
		if (sources.wind() instanceof Steering) {
			// Bands lie along the jet here. Turning the pattern would sweep it across the sky far from the world's
			// middle, so two patterns of fixed directions are mixed instead.
			double turns = StrictMath.atan2(field.get(ColumnField.JET_Z), field.get(ColumnField.JET_X)) / FIXED;
			double first = Math.floor(turns);
			// Where this noise is low the next direction shows: more places as the jet turns towards it.
			double pick = spread(20, 920, u / 700, v / 700);
			// A band has no front end: twelve directions make the half circle.
			double angle = Math.floorMod((int) first + (pick < turns - first ? 1 : 0), 12) * FIXED;
			room = streaks(veil, cover, u, v, StrictMath.cos(angle), StrictMath.sin(angle));
		} else {
			room = streaks(veil, cover, u, v, alongX, alongZ);
		}
		if (room <= 0) return;
		double base = field.get(ColumnField.JET_Y) - 8;
		if (base < ground) return;
		// Ice: too cold to hold water, so its amount goes with how much the air brings.
		double tau = Water.extinction(0.08 + 0.45 * Curves.smooth(0, 0.3, room), 1) * 4;
		map.add(cell, (int) base, (int) base + 4, tau, veil ? Kind.CIRROSTRATUS : Kind.CIRRUS);
	}

	/** How far the high cloud lies over its own threshold, in a pattern drawn out along one direction. */
	private double streaks(boolean veil, double cover, double u, double v, double cos, double sin) {
		double along = u * cos + v * sin, across = v * cos - u * sin;
		if (veil) return cover - spread(16, 910, along / 900, across / 500);
		double bend = 60 * spread(17, 911, along / 400, across / 400);
		double patch = cover - spread(18, 912, along / 700, across / 450);
		return Math.min(patch, 0.45 - spread(19, 913, along / 260, (across + bend) / 36));
	}

	/** Frays the rim of a sheet; a full cover stays whole. Each height brings its own cursor, for the same noise. */
	private double ragged(NoiseCursor cursor, double cover, WindLayer layer, double x, double z, double scale) {
		double value = cursor.value(sources.seed() + 914, (x - driftX[layer.ordinal()]) / scale,
				(z - driftZ[layer.ordinal()]) / scale);
		return (0.12 + 0.35 * Math.max(0, 1 - cover)) * (value - 0.5);
	}

	/** {@link Cover#noise} through two cursors. */
	private double spread(int which, int salt, double u, double v) {
		return Cover.noise(cursors[which], cursors[which + 24], sources.seed() + salt, u, v);
	}

	/** Cheaper noise for shape and strength, where an even spread does not matter. */
	private double soft(int which, WindLayer layer, double x, double z, double scale) {
		return cursors[which].value(sources.seed() + 900 + which, (x - driftX[layer.ordinal()]) / scale,
				(z - driftZ[layer.ordinal()]) / scale);
	}

	/** Even noise in the air moving with one wind layer, one blob per {@code scale} blocks. */
	private double noise(int which, WindLayer layer, double x, double z, double scale) {
		return Cover.noise(cursors[which], cursors[which + 24], sources.seed() + 900 + which, (x - driftX[layer.ordinal()]) / scale,
				(z - driftZ[layer.ordinal()]) / scale);
	}
}
