package dev.candela.weather.model;

import dev.candela.weather.Steering;
import dev.candela.weather.WeatherNoise;
import dev.candela.weather.WindModel;
import dev.candela.weather.WindLayer;

/** Fills columns. Holds scratch space, so use one per thread. */
public final class ColumnBuilder {
	private static final double AIR_MASS = 2600;
	private static final double LAPSE = 6.5;
	/** The model's mean surface wind before the climate scales it, measured by a script. */
	private static final double MEAN_WIND = 2.82;
	/** The steady speed of the seed that was measured with. */
	private static final double MEASURED_USUAL = 3.81;
	/** The same on the simulated wind, where the wind round the highs and lows is stronger. */
	private static final double MEAN_SIMULATED = 5.1;

	/** For the game tests only: km added to every level's lift, the air mass's noise left out; NaN off. */
	public static volatile double testLift = Double.NaN;
	/** For the game tests only: the low and middle cover and the rain of every column, NaN off. */
	public static volatile double testLow = Double.NaN, testMiddle = Double.NaN, testRain = Double.NaN;

	private final Sources sources;
	/** Room for the climate of a place looked up on the way. */
	private final float[] upwind = new float[ClimateRows.VALUES];
	private final Terrain terrain = new Terrain();
	/** Of the last column filled, its time's spells of rain included. */
	final Front front = new Front();
	private final ColumnWind wind = new ColumnWind();
	private final LandEffects effects = new LandEffects();

	private final Drift drift = new Drift();
	/** The large flow, null where the weather is not simulated on it. */
	private final Large large;
	private final Remote remote = new Remote();
	/** How much warmer and drier than here the air has come from, at each of three levels. */
	private final double[] warmer = remote.air.warmer;
	private final double[] drier = remote.air.drier;
	private final AirState state = new AirState(drier);
	/** Rank of the rain's score at the last column. */
	private double rank;
	/** The last column's spread after a night's cooling, the lie of the land left out. */
	private double nightAir;
	/** The last depression before lift and shadow. */
	private double still;
	/** Hour of the day of the last column. */
	private double hour;
	/** The depression above the ground where the climate is not measured. */
	private double unmeasured;

	public ColumnBuilder(Sources sources) {
		this.sources = sources;
		large = sources.wind() instanceof Steering steering ? new Large(steering) : null;
	}

	public Sources sources() {
		return sources;
	}

	public void fill(Column column, Moment moment, double x, double z) {
		fill(column, moment.gameTime(), moment.dayTime(), moment.rain(), moment.thunder(), x, z);
	}

	/** The same without a {@link Moment}, for loops that move through time. */
	void fill(Column column, long time, long dayTime, float rain, float thunder, double x, double z) {
		long ordered = time;
		time = sources.decree().clock(time);
		front.at(sources.outlook(), time, rain, thunder);
		drift.at(sources.wind(), time).day(dayTime);
		double steerX = drift.velocityX[0], steerZ = drift.velocityZ[0];
		terrain.read(sources.ground(), x, z, steerX, steerZ);
		if (large != null) large.at(time, x, z);
		hour = ClimateRows.hour(dayTime);
		remote.flow(large, sources, terrain, time, dayTime, x, z);
		double pressure = large != null ? large.p / 2 : Pressure.at(sources, drift, x, z);
		column.pressure = Math.clamp(pressure - 1.2 * front.drop, -1, 1);
		column.measured = terrain.measured;
		boolean tested = !Double.isNaN(testLift);
		for (int i = 0; i < state.n.length; i++) state.n[i] = tested ? 0 : airMass(i, x, z);
		if (sources.deciding() && terrain.measured) {
			// Higher is wetter.
			rank = Rank.deciding(1.2 * large.lift - 0.4 * large.p - 0.7 * state.n[3] - 0.25 * state.n[4]);
		}
		if (sources.deciding()) {
			rain = (float) sources.decree().rain(ordered, rain(time, x, z));
			thunder = (float) sources.decree().thunder(ordered, thunder(time, rain));
			front.from(large, rain, thunder);
		}
		if (!Double.isNaN(testRain)) {
			rain = (float) testRain;
			thunder = 0;
			if (sources.deciding()) front.from(large, rain, thunder);
		}
		column.rain = rain;
		column.thunder = thunder;
		column.dustAloft = 0;
		column.moisture = Moisture.local(terrain, front, drift, time);
		column.lift = terrain.lift;
		column.shadow = terrain.shadow;
		column.upslope = terrain.upslope;
		Large deciding = sources.deciding() ? large : null;
		double[] lift = state.motion.z;
		state.motion.at(deciding, remote, front, deciding != null ? deciding.p : column.pressure, terrain.lift, terrain.shadow);
		if (tested) {
			for (int i = 0; i < lift.length; i++) lift[i] += testLift;
		}
		System.arraycopy(lift, 0, column.motion, 0, lift.length);
		double rains = terrain.measured ? Curves.smooth(0, 1, terrain.climate[ClimateRows.RAINS]) : 1;
		column.fall = rain * Column.rainShare(terrain.upslope, terrain.shadow) * rains;
		// Where the switches are told, rain wets the air over two minutes, not with the game's five second ramp.
		float wet = front.known ? (float) front.wetting(time) : rain;
		double steer = Math.sqrt(steerX * steerX + steerZ * steerZ);
		double calm = 1 - Curves.smooth(3, 8, steer);
		ground(column, time, wet, calm);
		upperAir(time);
		if (terrain.measured) cover(column, wet, steer);
		layers(column);
		// The climate's share of the usual wind, before mountains: their limits stay in blocks a second.
		double blown = terrain.measured ? ClimateRows.wind(terrain.climate, hour) / meanWind() : 1;
		wind.clear = LandEffects.clear(terrain.measured
				? 1 - (1 - column.lowCover) * (1 - column.middleCover) * (1 - column.highCover) : front.low);
		wind.fill(column, sources, large, front, drift, dayTime, x, z, blown);
		if (terrain.measured) {
			double above = Math.sqrt(blown);
			column.windX[Column.MIXED] *= above;
			column.windZ[Column.MIXED] *= above;
		}
		if (!sources.deciding() || !terrain.measured) {
			column.frontLow = front.low;
			column.frontMiddle = front.mid;
			column.frontHigh = front.high;
		}
		column.freezing = freezing(column);
		content(column, wet);
		remote.sky(column, terrain, dayTime);
		Fog.fill(column, terrain, front, drift, dayTime, wet, 3 * state.n[0], calm, nightAir,
				terrain.measured ? Rank.of(-state.n[1] - 0.6 * (column.pressure + 1.2 * front.drop)) : 0);
		effects.apply(column, terrain, sources.ground(), time, dayTime, hour, wind.clear, x, z);
		Haze.fill(column, Math.max(front.clearing, wet));
		remote.deepen(column);
		LandEffects.blowingSnow(column, terrain);
		if (!Double.isNaN(testLow)) {
			column.lowCover = testLow;
			column.middleCover = testMiddle;
			column.frontLow = column.frontMiddle = Double.isNaN(testRain) ? 0 : testRain;
		}
	}

	/** The model's mean surface wind for this seed, before the climate scales it. */
	private double meanWind() {
		if (large != null) return MEAN_SIMULATED;
		return sources.wind() instanceof WindModel steady ? MEAN_WIND * steady.usual / MEASURED_USUAL : MEAN_WIND;
	}

	/** The state of the air over a place of measured climate, and the cloud that comes of it. */
	private void cover(Column column, float wet, double steer) {
		float[] climate = terrain.climate;
		state.ds = ds(climate, state.n[1]);
		state.d0 = climate[ClimateRows.AIR_D0];
		state.u1 = climate[ClimateRows.AIR_U1];
		state.u2 = climate[ClimateRows.AIR_U2];
		state.du1 = remote.air.source[0];
		state.du2 = remote.air.source[1];
		state.wg = wetGround(wet);
		state.dep = 0.35 * warmer[0] + (sources.deciding() ? large.warmth : 0) + 3 * state.n[0] - 2 * front.clearing;
		state.sun = drift.sun;
		state.water = terrain.water;
		state.snowy = terrain.snowy;
		state.shade = sources.deciding() ? large.shade : front.mid;
		state.hDay = drift.mixedDepth;
		state.windSpeed = steer;
		state.alt[0] = column.altitude[Column.SURFACE];
		state.levels();
		// Ordered rain comes from no state of the air: it makes the air under it saturated.
		state.cover(Curves.smooth(0, 0.6, column.rain));
		column.mixedDepth = 1000 * state.h;
		state.T[0] = column.skySurface - 9.8 * state.h / 2;
		column.lowCover = state.c0;
		column.middleCover = 1 - (1 - state.c1) * (1 - state.c2);
		column.highCover = state.c3;
		if (sources.deciding()) {
			double[] z = state.motion.z;
			column.frontLow = lifted(column.lowCover, z[0], column.rain);
			column.frontMiddle = lifted(column.middleCover, Math.max(z[1], z[2]), column.rain);
			column.frontHigh = lifted(column.highCover, z[3], column.rain);
		}
		// In rain the storm has its cells whatever the sky here is like otherwise.
		column.heapShare = Curves.lerp(Curves.smooth(0.02, 0.25, state.c0) * (1 - 0.45 * terrain.water), 1, Math.min(1, column.rain))
				* (1 - 0.75 * terrain.shadow * (1 - Curves.smooth(0, 0.6, column.rain)));
		column.wetShare = ClimateRows.wet(climate);
	}

	/** The share of a level's cloud that lifted air has made: a front's, and never less than what rains. */
	private static double lifted(double cover, double km, double rain) {
		return Math.max(cover * Curves.smooth(0, 0.4, km), rain);
	}

	/** 0..1: it rains while the sky's rank is within the climate's wet share of the top, the harder the higher. */
	private double rain(long time, double x, double z) {
		if (!terrain.measured) return 0;
		double wet = ClimateRows.wet(terrain.climate, time, hour);
		wet += Coast.lakeRain(sources.ground(), terrain, time, hour, drift.velocityX[0], drift.velocityZ[0],
				3 * state.n[0] + large.warmth, upwind, drift.offsetX[0], drift.offsetZ[0], x, z);
		// Sunned heights start their showers before the plain does.
		wet = Math.min(1, wet * (1 + 0.5 * LandEffects.summit(terrain, hour)));
		if (wet <= 0) return 0;
		// Mostly light: the hardest rain is at the very top of the ranks.
		double excess = Math.clamp((rank - 1 + wet) / wet, 0, 1);
		return excess * (0.2 + 0.8 * excess);
	}

	/** Thunder comes with hard rain out of warm air, and with cold fronts. */
	private double thunder(long time, double rain) {
		if (rain <= 0) return 0;
		double warm = ClimateRows.temperature(terrain.climate, time, hour) - LAPSE * Heights.metres(terrain.base) / 1000;
		return Curves.smooth(16, 28, warm + large.warmth)
				* Math.min(1, (1 + LandEffects.summit(terrain, hour))
						* Math.max(large.storm * Curves.smooth(0, 0.5, rain), Curves.smooth(0.55, 0.95, rain)));
	}

	/** What the low air holds besides the vapour of the air mass: moisture from the ground, dust and salt. */
	private void content(Column column, float rain) {
		column.groundY = terrain.height;
		column.surroundingY = terrain.across;
		column.hollow = terrain.hollow;
		double wetGround = wetGround(rain);
		double added = 1.6 * wetGround + 0.8 * terrain.water + 0.8 * terrain.forest + 2.5 * terrain.spray
				+ 1.2 * terrain.hollow * Math.max(0, -drift.warmth);
		column.groundSpread = Math.max(0, column.temperature[Column.SURFACE] - column.dewPoint[Column.SURFACE] - added);
		double windX = column.windX[Column.SURFACE], windZ = column.windZ[Column.SURFACE];
		double blowing = Curves.smooth(1.5, 6, Math.sqrt(windX * windX + windZ * windZ));
		double arid = Math.max(0, 1 - 2.5 * terrain.downfall) * (1 - terrain.water);
		column.dust = arid * (0.03 + 0.7 * blowing) * (1 - wetGround);
		if (terrain.measured) {
			// Sand lifts from about 6 m/s: the measured desert wind is often near it.
			double lifting = Curves.smooth(3, 10, Math.sqrt(windX * windX + windZ * windZ));
			column.dust = terrain.arid * (1 - terrain.water) * (0.03 + 0.7 * lifting) * (1 - wetGround);
		}
		column.salt = Math.min(1, terrain.water * (0.15 + 0.6 * blowing) + terrain.spray);
	}

	/** The surface, and what the sky over it starts from. */
	private void ground(Column column, long time, float rain, double calm) {
		double season = drift.season;
		double baseMetres = Heights.metres(terrain.base);
		double altitude = Heights.metres(terrain.height);
		boolean measured = terrain.measured;
		double mean = (measured ? ClimateRows.temperature(terrain.felt, time, hour)
				: -3 + 20 * terrain.temperature + season) + 3 * state.n[0] - 2 * front.clearing
				+ 0.35 * warmer[0] + (sources.deciding() ? large.warmth : 0);
		double dry = 1 - terrain.water;
		double swing = (3 + 4 * dry) * (1 - 0.6 * front.low);
		double damp = state.n[1];
		double depression = depression(measured ? terrain.felt : null, column, damp, rain);
		double nightDry = still;
		double atBase = mean - LAPSE * baseMetres / 1000;
		double dew = atBase - depression;
		double warmth = drift.warmth;
		// Cold air pools in hollows on clear, calm nights.
		// The measured hours already hold the day's swing and the open ground's night cooling.
		double night = (measured ? 0 : 2.5) * (1 - front.mid) * (0.4 + 0.6 * calm)
				* Math.max(0, -warmth);
		double sunned = measured ? 0 : swing;
		double warm = atBase + sunned * warmth - night;
		// What cloud is made from comes from the lowland for far round; the ground has its own air.
		double skyBase = atBase, skyDew = dew, skyDepression = depression;
		if (measured) {
			skyBase += ClimateRows.temperature(terrain.climate, time, hour) - ClimateRows.temperature(terrain.felt, time, hour);
			skyDepression = depression(terrain.climate, column, damp, rain);
			skyDew = skyBase - skyDepression;
			still = nightDry;
		}
		unmeasured = skyDepression;
		double skyWarm = skyBase + sunned * warmth - night;
		double climb = Math.max(0, altitude - baseMetres);
		double surface = risen(warm, dew, climb) + 1.5 * column.shadow;
		column.skySurface = risen(skyWarm, skyDew, climb) + 1.5 * column.shadow;
		column.condensation = baseMetres + 125 * Math.max(0, skyWarm - skyDew);
		// Ground cooling at night makes fog where it pools; it does not bring the free air's cloud down on the hills.
		column.airBase = baseMetres + 125 * Math.max(0, skyBase + sunned * Math.max(0, warmth) - skyDew);
		double snowy = terrain.snowy, lush = terrain.lush;
		column.heating = drift.sun * (1 - 0.8 * front.mid) * (0.4 + 0.6 * dry) * (1 - 0.5 * snowy);
		if (!measured) column.mixedDepth = Curves.lerp(150, drift.mixedDepth, 1 - 0.6 * front.low) * (1 - 0.4 * snowy);
		// Sinking air warms and lies as a lid.
		column.capStrength = (0.3 + 4 * Curves.smooth(-0.4, 0.9, column.pressure)) * (1 - 0.4 * lush) + 2 * snowy
				+ 3 * Math.max(0, -state.motion.z[1]);
		// Valley fog: the night's moisture against the night's cooling.
		double nightSpread = depression - swing - 2.5 * (0.4 + 0.6 * calm);
		// Left out too: lift and shadow, which change within a few blocks.
		nightAir = nightSpread - depression + still;
		column.fog = (1 - Curves.smooth(-2.5, 2.5, nightSpread)) * (0.3 + 0.7 * calm);
		column.altitude[Column.SURFACE] = altitude;
		column.temperature[Column.SURFACE] = surface;
		column.dewPoint[Column.SURFACE] = Math.min(surface, dew - 1.8 * climb / 1000);
		column.tropopause = Math.clamp(8200 + 2600 * terrain.temperature + 300 * season + 500 * column.pressure, 6000, 13000);
	}

	/** The temperature of the free, the upper and the jet air at their usual heights, warmed where it has sunk. */
	private void upperAir(long time) {
		boolean deciding = sources.deciding();
		double mean = terrain.measured ? ClimateRows.temperature(terrain.climate, time, 9) : -3 + 20 * terrain.temperature;
		if (deciding) mean += large.warmth;
		// A cold upper air makes the day unstable.
		double cold = state.n[2] + 0.5 * (deciding ? large.storm : front.storm)
				+ 0.5 * (deciding ? large.clearing : front.clearing);
		double[] z = state.motion.z;
		state.T[1] = mean + 0.6 * warmer[1] - LAPSE * state.alt[1] / 1000 - 1.5 * cold + 3.3 * Math.max(0, -z[1]);
		state.T[2] = mean + 0.6 * warmer[2] - 32 - 3 * cold + 3.3 * Math.max(0, -z[2]);
		state.T[3] = mean - 57 - 3 * cold + 3.3 * Math.max(0, -z[3]);
	}

	/** The levels above the ground, their damp from the state of the air where the climate is measured. */
	private void layers(Column column) {
		boolean measured = terrain.measured;
		double[] d = state.d;
		double altitude = column.altitude[Column.SURFACE], sky = column.skySurface;
		double low = measured ? d[0] : unmeasured;
		set(column, Column.MIXED, altitude + column.mixedDepth / 2, sky - 9.8 * column.mixedDepth / 2000, low);
		set(column, Column.CAP, altitude + column.mixedDepth,
				sky - 9.8 * column.mixedDepth / 1000 + column.capStrength,
				low * 0.7 + 3 * Math.max(0, column.pressure));
		double free = Math.max(state.alt[1], column.altitude[Column.CAP] + 200);
		double humid = 9 * state.n[3] + 3 * column.pressure + 8 * column.shadow - 6 * column.lift;
		set(column, Column.FREE, free, state.T[1] - LAPSE * (free - state.alt[1]) / 1000,
				measured ? d[1] : 11 + humid - 10 * front.mid);
		set(column, Column.UPPER, state.alt[2], state.T[2], measured ? d[2] : 14 + 11 * state.n[4] - 12 * front.mid);
		set(column, Column.JET, state.alt[3], state.T[3], measured ? d[3] : 13 + 13 * state.n[5] - 12 * front.high);
	}

	/** Forced ascent cools the air dry until it saturates, then more slowly. */
	private static double risen(double warm, double dew, double climb) {
		double saturates = Math.max(0, warm - dew) * 125;
		return warm - 9.8 * Math.min(climb, saturates) / 1000 - 6 * Math.max(0, climb - saturates) / 1000;
	}

	/** The depression of the air mass near the ground: the climate's, what it brought from upwind and its own. */
	private double ds(float[] climate, double airMass) {
		return Math.max(0.3, ClimateRows.depression(climate, hour) + 0.35 * drier[0]) * (1 + 0.25 * airMass);
	}

	/** 0..1 how wet the ground is, from the rain or the front that has passed. */
	private double wetGround(float rain) {
		return Math.max(front.clearing, 0.5 * rain);
	}

	/** How far below the air temperature the dew point lies near the ground; {@code climate} where it is measured. */
	private double depression(float[] climate, Column column, double airMass, float rain) {
		if (terrain.measured) {
			still = ds(climate, airMass) * (1 - 0.7 * rain);
			// The lee is drier by what the descending air warms and by the water it lost on the way over.
			return Math.max(0, still - 5 * column.lift + 10 * column.shadow);
		}
		double depression = 1.5 + 17 * (1 - column.moisture) + 4 * airMass + 2.5 * column.pressure;
		depression += 3 * terrain.arid;
		depression = Math.max(0.3, depression) * (1 - 0.7 * rain) * (1 - 0.4 * front.low)
				* (1 - 0.25 * terrain.lush) * (1 - 0.35 * terrain.snowy);
		still = depression;
		return Math.max(0, depression - 5 * column.lift + 6 * column.shadow);
	}

	/** -1..1 noise for one property of the air mass, each drifting with its own wind. */
	private double airMass(int which, double x, double z) {
		WindLayer layer = which < 3 ? WindLayer.LOW : which < 4 ? WindLayer.MID : WindLayer.HIGH;
		double scale = which == 5 ? AIR_MASS * 2 : AIR_MASS;
		double u = (x - drift.offsetX[layer.ordinal()]) / scale;
		double v = (z - drift.offsetZ[layer.ordinal()]) / scale;
		return Math.clamp(1.5 * WeatherNoise.gradient(sources.seed() + 71 * which + 11, u, v), -1, 1);
	}

	private static void set(Column column, int level, double altitude, double temperature, double depression) {
		column.altitude[level] = Math.max(altitude, column.altitude[level - 1] + 50);
		column.temperature[level] = temperature;
		column.dewPoint[level] = temperature - Math.max(0, depression);
	}

	private static double freezing(Column column) {
		if (column.temperature[Column.SURFACE] <= 0) return column.altitude[Column.SURFACE];
		for (int i = 1; i < Column.LEVELS; i++) {
			double above = column.temperature[i];
			if (above > 0) continue;
			double below = column.temperature[i - 1];
			return Curves.lerp(column.altitude[i - 1], column.altitude[i], below / (below - above));
		}
		return column.altitude[Column.JET];
	}
}
