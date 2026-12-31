package dev.candela.weather.model;

/** One thermal cloud at one moment, in world blocks. Reused: copy what you keep. */
public final class CellState {
	/** The same for the whole life of a cloud. */
	public long id;
	public double x;
	public double z;
	public double radius;
	public double baseY;
	public double topY;
	/** 0..1. */
	public double density;
	/** 0..1 how far it has broken up: edges go first. */
	public double erosion;
	/** 0 at birth, 1 at the end. */
	public double age;
	/** Horizontal lean in blocks per block of height, from wind shear. */
	public double leanX;
	public double leanZ;
	/** Flattened under the lid or at the tropopause. */
	public boolean flat;
	public double anvilRadius;
	public double anvilX;
	public double anvilZ;
	public double anvilBaseY;
	public double anvilTopY;
	public double anvilDensity;
	public byte kind;
	/** 0..1 rain out of the base, on the one rain scale. */
	public double rain;
	/** Its water, drop size, optical depth and fraying. */
	public final CloudWater water = new CloudWater();
	/** 0..1 how strongly air rises into it. */
	public double updraft;
	/** Temperature at the base, and the cloud's depth in metres. */
	public double baseTemperature;
	public double depth;
	/** Condensed water of a storm's ice, g/m3. [A] */
	private static final double ICE = 0.4;

	/** Condensed water of the anvil, g/m3: ice, so its rain does not thin it. */
	public double anvilWater() {
		return ICE * Curves.smooth(0, 0.3, anvilDensity);
	}

	/** 0..1 what is left of the water towards the frayed rim; {@code edge} 0 at the middle, 1 at the rim. */
	public double dry(double edge) {
		return 1 - Curves.smooth(0.8 - 0.6 * water.fray, 1, edge);
	}

	/**
	 * Condensed water, g/m3, a height above the base in metres; {@code edge} 0 at the middle, 1 at the rim.
	 * {@link #density} (0..1) stays beside it until the picture takes this; here it only brings a cloud in and out.
	 */
	public double waterAt(double above, double edge) {
		double height = above / Math.max(1, depth);
		double icy = Curves.smooth(3000, 4500, depth);
		double top = 1 - 0.6 * Curves.smooth(0.6, 1, height) * (1 - icy);
		// Rain empties the base first. A tower's top is ice, which falls slowly and lasts longest.
		double liquid = Water.inCloud(baseTemperature, above) * StrictMath.pow(water.water, 4 - 3 * Math.min(1, height));
		double ice = above <= depth ? ICE * icy * Curves.smooth(0.35, 0.65, height) : 0;
		double present = Curves.smooth(0, 0.4, density) * (1 - erosion * 0.5);
		return Math.max(liquid, ice) * top * dry(edge) * present;
	}
}
