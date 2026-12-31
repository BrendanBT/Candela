package dev.candela.weather;

/**
 * The weather at one place and time, as a pure function of the seed, the wind, the climate tiles, the time and vanilla's
 * rain and thunder. Vanilla stays in charge of rain: this only shapes where it looks heavier or lighter.
 */
public final class WeatherModel {
	/** The most precipitation shown while vanilla is not raining: virga and mist only. */
	public static final float CALM_PRECIPITATION = 0.1F;
	/** Blocks per cell of the synoptic noise. */
	private static final double SYSTEM = 1400;
	private static final double[] UPWIND = {96, 256, 512};
	private static final double[] UPWIND_WEIGHT = {0.5, 0.3, 0.2};

	private WeatherModel() {
	}

	/** Everything is 0..1. Type runs from stratus (0) through cumulus to storm (1). */
	public record Sample(float low, float mid, float high, float type, float precipitation, float density) {
	}

	/** The parts that are the same everywhere at one time, so a map works them out once. */
	public record Frame(double[] offsetX, double[] offsetZ, double windX, double windZ, double drift, double sun, double morning,
			double season, double rain, double thunder) {
		public static Frame of(WindModel wind, long gameTime, long dayTime, float rain, float thunder) {
			WindLayer[] layers = WindLayer.values();
			double[] offsetX = new double[layers.length];
			double[] offsetZ = new double[layers.length];
			for (WindLayer layer : layers) {
				offsetX[layer.ordinal()] = wind.offsetX(layer, gameTime);
				offsetZ[layer.ordinal()] = wind.offsetZ(layer, gameTime);
			}
			double x = wind.velocityX(WindLayer.LOW, gameTime), z = wind.velocityZ(WindLayer.LOW, gameTime);
			// Not quite a unit vector in a near calm, so the direction cannot flip in one step.
			double speed = Math.max(Math.hypot(x, z), 1);
			// Noon is 6000.
			double sun = Math.max(0, Math.sin(Math.floorMod(dayTime, 24000L) * (Math.PI * 2 / 24000)));
			// Greatest an hour after sunrise, gone by noon.
			double early = Math.max(0, Math.cos((Math.floorMod(dayTime, 24000L) - 1000) * (Math.PI * 2 / 24000)));
			// A slow rise and fall over days, like seasons.
			double season = Math.sin(gameTime * (Math.PI * 2 / (24000 * 9)));
			return new Frame(offsetX, offsetZ, x / speed, z / speed, gameTime * 0.00004, sun, early * early * early * early, season,
				Math.clamp(rain, 0, 1), Math.clamp(thunder, 0, 1));
		}
	}

	public static Sample sample(long seed, WindModel wind, ClimateSnapshot climate, long gameTime, long dayTime, float rain, float thunder,
			double x, double z) {
		return sample(seed, Frame.of(wind, gameTime, dayTime, rain, thunder), climate, x, z);
	}

	public static Sample sample(long seed, Frame frame, ClimateSnapshot climate, double x, double z) {
		double moisture = 0;
		double ridge = 0;
		double height = climate.height(x, z);
		for (int i = 0; i < UPWIND.length; i++) {
			double px = x - frame.windX * UPWIND[i], pz = z - frame.windZ * UPWIND[i];
			double parched = Math.max(0, climate.temperature(px, pz) - 1.2) * (1 - climate.downfall(px, pz));
			moisture += UPWIND_WEIGHT[i] * (0.6 * climate.water(px, pz) + 0.5 * (climate.downfall(px, pz) - 0.4) - 0.3 * parched);
			ridge = Math.max(ridge, climate.height(px, pz) - height);
		}
		double rise = frame.windX * climate.slopeX(x, z) + frame.windZ * climate.slopeZ(x, z);
		double lift = Math.clamp(rise * 2, 0, 0.35);
		double dry = Math.clamp(-rise * 2, 0, 0.25) + Math.clamp((ridge - 16) / 200, 0, 0.2);
		double warm = smooth(0.7, 1.2, climate.temperature(x, z));
		double land = 1 - climate.water(x, z);
		// Warm moist ground bubbles up by day; dry ground has little to lift.
		double thermal = frame.sun * warm * land * Math.clamp(0.3 + climate.downfall(x, z), 0, 1);
		// Cool water keeps the air above it flat.
		double coolSea = climate.water(x, z) * (1 - warm);
		double local = moisture + lift - dry;

		double low = noise(seed, frame, WindLayer.LOW, x, z, SYSTEM) + 0.6 * local + 0.18 * thermal;
		double mid = noise(seed + 101, frame, WindLayer.MID, x, z, SYSTEM * 1.3) + 0.3 * local;
		double high = noise(seed + 202, frame, WindLayer.HIGH, x, z, SYSTEM * 2) + 0.15 * moisture;
		double unsettled = noise(seed + 303, frame, WindLayer.LOW, x, z, SYSTEM * 0.7);
		double instability = Math.clamp(0.6 * unsettled + 0.35 * thermal + 0.6 * lift - 0.4 * dry + 0.12 * frame.sun - 0.22 * coolSea - 0.05
			+ 0.5 * frame.thunder, 0, 1);

		// Fair weather is scattered cumulus; only a calm, stable sky (stratus) may nearly close without rain.
		double stratus = (1 - smooth(0.1, 0.22, instability)) * smooth(0.7, 0.95, low);
		double lowCover = overcast(0.04 + 0.52 * smooth(0.15, 0.85, low) + 0.35 * stratus, frame, 0.83, 0.97);
		// Altocumulus likes moist mornings; both upper decks wax and wane slowly.
		double midCover = overcast(smooth(0.5, 0.9, mid + 0.16 * frame.morning * Math.clamp(0.5 + local, 0, 1) + 0.07 * frame.season),
			frame, 0.75, 1);
		double highCover = overcast(smooth(0.4, 0.9, high - 0.08 * frame.season), frame, 0.66, 1);

		double calm = CALM_PRECIPITATION * smooth(0.7, 1, smooth(0.4, 0.85, low));
		double heavy = 0.35 + 0.65 * Math.clamp(low + lift, 0, 1);
		// Biomes without precipitation have no downfall in vanilla.
		double wet = smooth(0, 0.1, climate.downfall(x, z));
		double precipitation = wet * (calm * (1 - frame.rain) + frame.rain * heavy);
		double density = Math.clamp(0.2 + 0.4 * lowCover + 0.25 * instability + 0.15 * frame.rain, 0, 1);
		return new Sample((float) lowCover, (float) midCover, (float) highCover, (float) instability, (float) precipitation, (float) density);
	}

	/** Rain pulls cover up towards overcast, in proportion to how hard it rains. */
	private static double overcast(double cover, Frame frame, double full, double storm) {
		return cover + (Math.max(cover, full + (storm - full) * frame.thunder) - cover) * frame.rain;
	}

	/** Seeded noise carried along by a layer's wind, with a slower second field so shapes also change. */
	private static double noise(long seed, Frame frame, WindLayer layer, double x, double z, double scale) {
		double u = (x - frame.offsetX[layer.ordinal()]) / scale;
		double v = (z - frame.offsetZ[layer.ordinal()]) / scale;
		double value = 0.7 * WeatherNoise.octaves(seed, u, v, 3) + 0.3 * WeatherNoise.octaves(seed + 17, u * 1.7 + frame.drift, v * 1.7, 2);
		return Math.clamp(0.5 + (value - 0.5) * 1.8, 0, 1);
	}

	private static double smooth(double from, double to, double value) {
		double t = Math.clamp((value - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}
}
