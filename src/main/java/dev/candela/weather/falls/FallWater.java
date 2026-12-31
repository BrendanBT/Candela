package dev.candela.weather.falls;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * What the falls put into the air, as plain data for the weather. It comes from the world and the weather alone, so it is
 * the same at every particle quality; the squares only draw it. Nothing reads it back from the GPU.
 */
public final class FallWater {
	/** The most plumes kept, and the most they give out together in kilograms a second. */
	public static final int MOST = 64;
	public static final double LIMIT = 40;

	/** Kilograms of water a second, spread from the foot of a fall up to {@code height} and out to {@code radius} blocks. */
	public record Plume(double x, double y, double z, double rate, double height, double radius) {
	}

	private final List<Plume> plumes;

	private FallWater(List<Plume> plumes) {
		this.plumes = plumes;
	}

	public static final FallWater NONE = new FallWater(List.of());

	public static FallWater of(List<Fall> falls, Function<Fall, SprayWeather> weather) {
		List<Fall> largest = new ArrayList<>(falls);
		largest.sort(Comparator.comparingDouble(SprayPlan::amount).reversed());
		List<Plume> out = new ArrayList<>();
		double total = 0;
		for (int i = 0; i < largest.size() && i < MOST && total < LIMIT; i++) {
			Fall fall = largest.get(i);
			// Rock breaks more of the water up than a pool does; a foot in mid air breaks none.
			double splash = fall.splash() == Fall.Splash.WATER ? 1 : fall.splash() == Fall.Splash.ROCK ? 1.2 : 0.5;
			double rate = Math.min(LIMIT - total, Math.min(6, SprayPlan.amount(fall) * splash * weather.apply(fall).mist()));
			if (rate <= 0) continue;
			total += rate;
			out.add(new Plume(fall.centreX(), fall.surface(), fall.centreZ(), rate, Math.clamp(fall.height() / 3.0, 3, 12),
				Math.min(32, 3 + 4 * Math.sqrt(rate))));
		}
		return new FallWater(List.copyOf(out));
	}

	public List<Plume> plumes() {
		return this.plumes;
	}

	/** Kilograms of water a second added near a point: each plume's rate, fading with distance from its foot. */
	public double near(double x, double y, double z) {
		double sum = 0;
		for (Plume p : this.plumes) {
			double dx = x - p.x(), dy = (y - p.y()) / p.height(), dz = z - p.z();
			sum += p.rate() * Math.exp(-(dx * dx + dz * dz) / (p.radius() * p.radius()) - dy * dy);
		}
		return sum;
	}
}
