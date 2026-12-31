package dev.candela.weather.falls;

import dev.candela.Settings;
import dev.candela.particle.Emitter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/**
 * Which falls get particles and how many: nearest and largest first, limited by level and distance, and no single fall may
 * take the whole buffer.
 */
public final class SprayPlan {
	/** Particles alive per unit of amount, and the limits of one level. */
	public record Level(int drops, int mist, int budget, int perFall, int falls, double reach) {
		public static final Level HIGH = new Level(2000, 40, 32000, 27000, 24, 64);
		public static final Level EXTREME = new Level(4500, 100, 96000, 63000, 48, 96);
	}

	/** Mean lives in seconds, as particle/emit.comp deals them. */
	private static final double SHED_LIFE = 0.9, BURST_LIFE = 0.8;
	public static final double MIST_LIFE = 4.0;

	private record Near(Fall fall, double distance, double score) {
	}

	private SprayPlan() {
	}

	/** Wider and taller is more, and a trickle much less than its share. */
	public static double amount(Fall fall) {
		double e = fall.strength();
		return e * e / (e + 0.4);
	}

	public static List<Emitter> plan(List<Fall> falls, double x, double y, double z, Level level, Function<Fall, SprayWeather> weather,
			ToIntFunction<Fall> open) {
		List<Near> near = new ArrayList<>();
		for (Fall fall : falls) {
			double dx = Math.max(0, Math.max(fall.minX() - x, x - fall.maxX() - 1));
			double dy = Math.max(0, Math.max(fall.foot() - y, y - fall.top()));
			double dz = Math.max(0, Math.max(fall.minZ() - z, z - fall.maxZ() - 1));
			double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (distance <= level.reach() && amount(fall) > 0) {
				near.add(new Near(fall, distance, amount(fall) / (1 + distance * distance / 576)));
			}
		}
		near.sort(Comparator.comparingDouble(Near::score).reversed());
		List<Emitter> out = new ArrayList<>();
		double left = level.budget();
		for (int i = 0; i < near.size() && i < level.falls() && left >= 1; i++) {
			Fall fall = near.get(i).fall();
			SprayWeather air = weather.apply(fall);
			double thin = 1 - 0.6 * Math.clamp((near.get(i).distance() - 32) / (level.reach() - 32), 0, 1);
			double share = amount(fall) * thin * Settings.particleDensity / 100.0;
			// A trickle stays small.
			double drops = level.drops() * share * air.drops() * (0.225 + 0.775 * Math.clamp((fall.strength() - 0.4) * 2, 0, 1));
			double mist = fall.strength() >= 0.5 && fall.splash() != Fall.Splash.NONE ? level.mist() * share * air.mist() : 0;
			double fit = Math.min(1, Math.min(level.perFall(), left) / Math.max(1, drops + mist));
			drops *= fit;
			mist *= fit;
			left -= drops + mist;
			int sides = open.applyAsInt(fall);
			boolean lands = fall.splash() != Fall.Splash.NONE;
			add(out, Emitter.Kind.SHED, fall, sides, drops * (lands ? 0.35 : 1) / SHED_LIFE, 1, air);
			if (lands) add(out, Emitter.Kind.BURST, fall, sides, drops * 0.65 / BURST_LIFE, 1, air);
			add(out, Emitter.Kind.MIST, fall, sides, mist / (MIST_LIFE * air.linger()), air.linger(), air);
		}
		return out;
	}

	private static void add(List<Emitter> out, Emitter.Kind kind, Fall fall, int open, double rate, double linger, SprayWeather air) {
		if (rate <= 0) return;
		out.add(new Emitter(kind, fall.centreX(), fall.surface(), fall.centreZ(), (fall.maxX() - fall.minX() + 1) * 0.5F,
			(float) (fall.top() - fall.surface()), (fall.maxZ() - fall.minZ() + 1) * 0.5F, open, (float) rate, (float) linger, air.frost()));
	}
}
