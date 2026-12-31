package dev.candela.weather.rain;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherSeed;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.WindModel;
import dev.candela.weather.cloud.Clouds;
import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** The Rain uniform block. Everything that must not lose precision is wrapped here, in doubles. */
final class RainUniforms {
	static final int SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4()
		.putVec4().putVec4().putVec4().putVec4().putVec4().putVec4()
		.putVec4().putVec4().putVec4().putVec4().get();
	private static final int[] FLAKES = {0, 20000, 32000, 56000, 96000};
	private static final int[] VEILS = {0, 32, 96, 96, 96};
	private static final int[] RADIUS = {0, 16, 20, 24, 24};
	private static final double HEIGHT = 20, SPLASH_BOX = 24;
	/** Rain is slower than the cloud it left (shear), and gusts come on top. */
	private static final double SHARE = 0.25, SHEET_BOX = 192;
	/** How far the cloud a drop left has moved on since: the whole difference in wind aloft. */
	private static final double SHEAR = 0.8;
	/** The middle speed of rain, a radian of the gust's wave in blocks, and the steepest lean that is no limit. */
	private static final double FALL = 9.5, WAVE = Math.PI / 64;
	private static final float FREE = 1.0e6F;
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static SkyWind own;
	private static final double[] FALLEN = new double[4];
	private static double last;

	private RainUniforms() {
	}

	/** The weather's wind; the same one from the seed in Ultra light. */
	static SkyWind model(ClientLevel level) {
		SkyWind shared = LocalWeather.wind();
		if (shared != null) return shared;
		if (!world.refersTo(level)) {
			world = new WeakReference<>(level);
			own = new WindModel(WeatherSeed.of(level));
		}
		return own;
	}

	/** Returns the number of quads. */
	static int write(Std140Builder out, ClientLevel level, Vec3 eye, int width, int height) {
		float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		double ticks = level.getGameTime() + (double) partial;
		boolean held = !Double.isNaN(Rain.testTime);
		double time = held ? Rain.testTime : ticks * 0.05;
		if (held) ticks = time * 20;
		float rain = level.getRainLevel(partial), thunder = level.getThunderLevel(partial);
		int tier = Feature.RAIN.level();
		double extent = 2 * RADIUS[tier];
		float strength = RainState.at(eye, ticks, rain, thunder);
		Rain.strength = strength;
		RainLevels look = RainLevels.at(strength);
		fall(time, look.speed());
		SkyWind model = model(level);
		boolean live = Rain.testWind == null && RainAir.take(level, eye, ticks, FALL * look.speed(), held);
		double windX, windZ, offsetX, offsetZ, gust = 0, shearX = 0, shearZ = 0;
		if (Rain.testWind != null) {
			windX = Rain.testWind[0];
			windZ = Rain.testWind[1];
			offsetX = windX * time;
			offsetZ = windZ * time;
		} else {
			// The offsets are the wind's own integral: exact, and they never jump when it changes.
			double x = model.velocityX(WindLayer.LOW, ticks), z = model.velocityZ(WindLayer.LOW, ticks);
			if (live) {
				windX = RainAir.rainX;
				windZ = RainAir.rainZ;
				offsetX = held ? windX * time : RainAir.RAIN.x;
				offsetZ = held ? windZ * time : RainAir.RAIN.z;
				gust = RainAir.rainGust;
			} else {
				windX = SHARE * x;
				windZ = SHARE * z;
				offsetX = SHARE * model.offsetX(WindLayer.LOW, ticks);
				offsetZ = SHARE * model.offsetZ(WindLayer.LOW, ticks);
				gust = model.gustiness(WindLayer.LOW, ticks, thunder) * Math.hypot(windX, windZ) * 0.8 * look.gust();
			}
			shearX = (SHEAR - 1) * x;
			shearZ = (SHEAR - 1) * z;
		}
		double snowX = windX, snowZ = windZ, snowOffsetX = offsetX, snowOffsetZ = offsetZ, snowGust = gust, phase = 0, snowPhase = 0;
		if (live) {
			snowX = RainAir.snowX;
			snowZ = RainAir.snowZ;
			snowOffsetX = held ? snowX * time : RainAir.SNOW.x;
			snowOffsetZ = held ? snowZ * time : RainAir.SNOW.z;
			snowGust = RainAir.snowGust;
			phase = mod(WAVE * (3 * offsetX + offsetZ), 2 * Math.PI);
			snowPhase = mod(WAVE * (3 * snowOffsetX + snowOffsetZ), 2 * Math.PI);
		}
		// Slanted by the wind and the fall alone, and blown in under roofs.
		boolean free = live || Rain.testWind != null;
		Rain.windX = (float) windX;
		Rain.windZ = (float) windZ;
		Rain.snowX = (float) snowX;
		Rain.snowZ = (float) snowZ;
		Rain.gust = (float) gust;
		Rain.snowGust = (float) snowGust;
		Rain.gustPhase = (float) phase;
		Rain.snowGustPhase = (float) snowPhase;
		Rain.fall = (float) (live ? RainAir.fall : FALL * look.speed());
		Rain.travelX = mod(offsetX, RainAir.WRAP);
		Rain.travelZ = mod(offsetZ, RainAir.WRAP);
		Rain.snowTravelX = mod(snowOffsetX, RainAir.WRAP);
		Rain.snowTravelZ = mod(snowOffsetZ, RainAir.WRAP);
		float share = RainLevels.tier(tier) * Settings.particleDensity / 100.0F;
		int drops = (int) (look.drops() * share);
		int splashes = (int) (look.splashes() * share * Math.min(rain * 2, 1));
		Rain.drops = drops;
		int falling = Math.max(drops, (int) (FLAKES[tier] * (Settings.particleDensity / 100.0)));
		Rain.splashPoints = splashes;
		out.putVec4((float) mod(eye.x, CoverMap.SIZE), (float) eye.y, (float) mod(eye.z, CoverMap.SIZE), tier);
		out.putVec4((float) extent, (float) mod(eye.x - offsetX, extent), (float) mod(eye.z - offsetZ, extent), (float) HEIGHT);
		out.putVec4((float) FALLEN[0], (float) FALLEN[1], (float) FALLEN[2], (float) FALLEN[3]);
		out.putVec4((float) mod(time * 1.0, HEIGHT), (float) mod(time * 1.2, HEIGHT), (float) mod(time * 1.4, HEIGHT), (float) mod(eye.y, HEIGHT));
		out.putVec4((float) windX, (float) windZ, rain, (float) mod(time, 1200));
		out.putVec4(falling, splashes, width, height);
		out.putVec4((float) mod(eye.x, SPLASH_BOX), (float) mod(eye.z, SPLASH_BOX), CoverMap.highest(), (float) SPLASH_BOX);
		out.putVec4((float) gust, (float) mod(eye.x - offsetX, SHEET_BOX), (float) mod(eye.z - offsetZ, SHEET_BOX), free ? FREE : look.lean());
		double base = Settings.simulated() ? Clouds.lowBase() : Double.NaN;
		out.putVec4((float) shearX, (float) shearZ, Double.isNaN(base) ? 1000 : (float) (base - eye.y), Double.isNaN(base) ? 0 : 1);
		var column = Rain.testColumn;
		if (column == null) out.putVec4(0, 0, 0, drops);
		else out.putVec4((float) (column.getX() - eye.x), (float) (column.getZ() - eye.z), 1, drops);
		out.putVec4(look.length(), look.width() * Math.max(height, 1440) / 1440.0F, look.tierAlpha(tier), look.splashSize());
		out.putVec4(look.speed(), free ? 1 : look.drive(), look.sheets(), look.veil());
		out.putVec4((float) snowX, (float) snowZ, (float) snowGust, (float) snowPhase);
		out.putVec4((float) mod(eye.x - snowOffsetX, extent), (float) mod(eye.z - snowOffsetZ, extent), (float) phase, free ? 1 : 0);
		return rain <= 0 || Rain.testHidden ? 0 : falling + 3 * splashes + VEILS[tier];
	}

	/** Sums the fall, so a change of speed with the strength never moves a drop in a jump. */
	private static void fall(double time, double speed) {
		double step = time - last;
		boolean fresh = !Double.isNaN(Rain.testTime) || step < 0 || step > 1;
		last = time;
		for (int i = 0; i < 4; i++) {
			FALLEN[i] = mod(fresh ? time * (8 + i) * speed : FALLEN[i] + step * (8 + i) * speed, HEIGHT);
		}
	}

	private static double mod(double value, double size) {
		return value - Math.floor(value / size) * size;
	}
}
