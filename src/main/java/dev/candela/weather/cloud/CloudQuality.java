package dev.candela.weather.cloud;

import dev.candela.Quality;

/**
 * Everything a cloud quality level changes. Cover and cloud positions are the same at every level.
 *
 * @param level    0 (Low) to 3 (Extreme): which kinds show
 * @param range    times the game's cloud range
 * @param cell     blocks per cell of the low deck near the camera
 * @param upper    blocks per cell of the middle and high decks
 * @param near     radius, in base cells, inside which the finer low cells are used
 * @param detail   0..1: billowing profiles and finer edges
 * @param refresh  ticks between looks for a changed pattern, per deck
 * @param shade    columns looked through towards the sun, east and west, for a cloud's own shadow
 * @param edgeGlow light through thin parts and edges with the sun behind
 */
public record CloudQuality(int level, float range, int cell, int upper, int near, float detail, int refresh, int shade, boolean edgeGlow) {
	public static final CloudQuality LOW = new CloudQuality(0, 0.5F, 12, 24, 0, 0, 40, 0, false);
	public static final CloudQuality MEDIUM = new CloudQuality(1, 0.75F, 12, 16, 0, 0.6F, 20, 2, false);
	public static final CloudQuality HIGH = new CloudQuality(2, 1, 12, 12, 0, 1, 10, 4, true);
	public static final CloudQuality EXTREME = new CloudQuality(3, 1.25F, 6, 10, 32, 1, 10, 6, true);

	/** Low shows the low deck and one flat high one. */
	boolean has(CloudLayer layer) {
		return level > 0 || layer != CloudLayer.MID;
	}

	public static CloudQuality of(Quality level) {
		return switch (level) {
			case OFF, LOW -> LOW;
			case MEDIUM -> MEDIUM;
			case HIGH -> HIGH;
			case ULTRA -> EXTREME;
		};
	}
}
