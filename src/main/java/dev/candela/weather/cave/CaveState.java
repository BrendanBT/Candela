package dev.candela.weather.cave;

import java.util.List;

/** The air of the roofed spaces at one moment, not changed afterwards. */
public final class CaveState {
	/** {@code flows}: m3 per second into each opening; {@code exchange}: blocks per second both ways through a single one. */
	public record Region(float temperature, float moisture, float draft, int volume, float openness, double[] flows, double exchange) {
	}

	static final int TEMPERATURE = 0, VAPOUR = 1, WIND_X = 2, WIND_Y = 3, WIND_Z = 4, VALUES = 5;

	private final CaveModel model;
	private final float[] values;
	private final List<Region> regions;
	private final Outside outside;

	CaveState(CaveModel model, float[] values, List<Region> regions, Outside outside) {
		this.model = model;
		this.values = values;
		this.regions = regions;
		this.outside = outside;
	}

	public List<Region> regions() {
		return regions;
	}

	public Outside outside() {
		return outside;
	}

	public void air(double x, double y, double z, AirAt out) {
		int i = model.at((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
		if (i < 0) {
			out.region = -1;
			out.temperature = (float) outside.temperature();
			out.moisture = (float) outside.moisture();
			out.condensed = 0;
			out.windX = (float) outside.windX();
			out.windY = 0;
			out.windZ = (float) outside.windZ();
			out.dust = 0;
			out.kind = DustKind.NONE;
			out.biome = "";
			return;
		}
		int at = i * VALUES;
		double capacity = dev.candela.weather.AirWater.SHARED.capacity(values[at + TEMPERATURE]);
		BiomeAir biome = model.biomes[model.biome[i]];
		out.region = model.result.region[model.node[i]];
		out.temperature = values[at + TEMPERATURE];
		out.moisture = (float) Math.min(1, values[at + VAPOUR] / capacity);
		out.condensed = (float) dev.candela.weather.AirWater.SHARED.condensed(values[at + TEMPERATURE], values[at + VAPOUR]);
		out.windX = values[at + WIND_X];
		out.windY = values[at + WIND_Y];
		out.windZ = values[at + WIND_Z];
		out.dust = (float) (0.3 * (1 - out.moisture) * (0.3 + Math.min(out.draft(), 1)));
		out.kind = model.lava[i] > 0 ? DustKind.EMBERS : model.ice[i] > 0.25F ? DustKind.ICE : biome.spores() ? DustKind.SPORES
			: out.dust > 0.01F ? DustKind.DUST : DustKind.NONE;
		out.biome = biome.name();
	}
}
