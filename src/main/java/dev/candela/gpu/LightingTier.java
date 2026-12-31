package dev.candela.gpu;

public enum LightingTier {
	RASTER,
	RTGI,
	PATH_TRACED;

	// A "10 GB" card reports slightly under 10 GiB.
	private static final long PATH_TRACING_VRAM = 9L << 30;

	/** Default tier for this hardware. Players with ray tracing support may still pick any tier. */
	public static LightingTier recommend(boolean rayTracing, boolean discrete, long vramBytes) {
		if (!rayTracing) {
			return RASTER;
		}
		// Integrated GPUs can expose ray queries but are far too slow to use them by default.
		if (!discrete) {
			return RASTER;
		}
		return vramBytes >= PATH_TRACING_VRAM ? PATH_TRACED : RTGI;
	}
}
