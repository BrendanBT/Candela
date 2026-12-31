package dev.candela.weather.light;

/** Makes keyframes of one size from the spans. Holds all scratch space: one job at a time. */
public final class LightVolumeBuilder {
	private final LightGrid grid;
	private final float[] density, share;
	private final LightSweep sweep;
	private final LightPack pack;

	public LightVolumeBuilder(LightGrid grid) {
		this.grid = grid;
		density = new float[grid.side() * grid.side() * grid.levels()];
		share = new float[density.length];
		sweep = new LightSweep(grid);
		pack = new LightPack(grid);
	}

	public LightGrid grid() {
		return grid;
	}

	/** Fills {@code out} with the light on the window around (x, z). */
	public void build(SpanSource spans, double x, double z, LightSun sun, LightVolume out) {
		int originX = grid.origin(x), originZ = grid.origin(z);
		out.move(originX, originZ);
		LightFill.fill(grid, spans, originX, originZ, density);
		sweep.sweep(sun, density, share);
		pack.pack(sun, density, share, out.texels());
	}
}
