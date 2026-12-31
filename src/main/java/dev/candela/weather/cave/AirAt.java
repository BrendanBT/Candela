package dev.candela.weather.cave;

/** The air at one place, inside or out. Reused by the caller. Wind in blocks per second, water in g per m3. */
public final class AirAt {
	/** -1 outdoors, else the index of the roofed space. */
	public int region;
	/** Celsius. */
	public float temperature;
	/** Relative humidity 0..1. */
	public float moisture;
	public float condensed;
	public float windX, windY, windZ;
	public float dust;
	public DustKind kind = DustKind.NONE;
	public String biome = "";

	public double draft() {
		return Math.sqrt(windX * windX + windY * windY + windZ * windZ);
	}
}
