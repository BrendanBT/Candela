package dev.candela.render;

/**
 * What a bloom quality level changes.
 *
 * @param shift the first level is the screen size halved this many times
 * @param first shader define that picks the first filter and how it finds emitters
 * @param volume whether the light volume must be kept current; without it, it is only read when something else updates it
 * @param smooth four taps when adding the glow to the scene, otherwise one
 * @param missing narrow levels this leaves out that still count when the strength is shared, to keep the brightness of the others
 */
record BloomLevel(int shift, String first, boolean volume, boolean smooth, int missing) {
	private static final BloomLevel[] LEVELS = {
		new BloomLevel(3, "LIGHT", false, false, 1),
		new BloomLevel(2, "FOUR", true, false, 0),
		new BloomLevel(1, "INNER", true, true, 0),
		new BloomLevel(1, "ALL", true, true, 0)
	};

	/** @param level 1 is low, 4 is ultra */
	static BloomLevel of(int level) {
		return LEVELS[level - 1];
	}

	/** The widest level stays about the same share of the screen at any resolution. */
	int count(int screenHeight) {
		int full = Math.clamp(31 - Integer.numberOfLeadingZeros(Math.max(1, screenHeight / 16)), 3, 6);
		return Math.max(2, full - (this.shift - 1));
	}
}
