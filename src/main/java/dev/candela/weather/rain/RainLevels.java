package dev.candela.weather.rain;

/**
 * How rain looks at each point of the scale, each part on its own curve: mist, drizzle, light, steady, heavy,
 * downpour, thunderstorm. Drops and splashes are for full particle density on the High tier; length and splash size
 * are in blocks, width in pixels at 1440 lines, speed a share of the usual fall, lean the steepest slant as sideways
 * over down, drive how strongly the wind tilts a streak.
 */
public record RainLevels(float drops, float length, float width, float alpha, float speed, float lean, float drive,
		float gust, float sheets, float splashes, float splashSize, float veil) {
	private static final float[] AT = {0, 0.2F, 0.4F, 0.6F, 0.75F, 0.88F, 1};
	private static final float[][] CURVES = {
		{700, 2000, 5000, 10000, 14000, 18000, 22000},        // drops
		{0.03F, 0.05F, 0.12F, 0.2F, 0.25F, 0.3F, 0.42F},      // length
		{0.6F, 0.7F, 0.9F, 1.1F, 1.25F, 1.4F, 1.5F},          // width
		{0.15F, 0.22F, 0.3F, 0.38F, 0.39F, 0.4F, 0.56F},        // alpha
		{0.45F, 0.6F, 0.85F, 1, 1.05F, 1.1F, 1.2F},           // speed
		{0.09F, 0.11F, 0.18F, 0.27F, 0.31F, 0.36F, 0.577F},   // lean: 5 to 15 degrees, 30 in a storm
		{0.7F, 0.8F, 0.9F, 1, 1.1F, 1.25F, 1.9F},             // drive
		{0.4F, 0.5F, 0.7F, 1, 1.2F, 1.4F, 2.2F},              // gust
		{0.1F, 0.15F, 0.25F, 0.4F, 0.5F, 0.6F, 0.9F},         // sheets
		{0, 30, 150, 350, 500, 650, 800},                     // splashes
		{0.02F, 0.02F, 0.03F, 0.04F, 0.045F, 0.055F, 0.065F}, // splash size
		{0.01F, 0.02F, 0.035F, 0.055F, 0.075F, 0.095F, 0.12F} // veil
	};
	/** By Quality: off, Low, Medium, High, Ultra. Fewer drops are each drawn stronger, so it rains as hard. */
	private static final float[] TIERS = {0, 0.5F, 0.75F, 1, 1.3F};

	public static RainLevels at(float strength) {
		float s = Math.clamp(strength, 0, 1);
		int i = 0;
		while (i < AT.length - 2 && s > AT[i + 1]) i++;
		float t = (s - AT[i]) / (AT[i + 1] - AT[i]);
		float[] v = new float[CURVES.length];
		for (int n = 0; n < v.length; n++) v[n] = CURVES[n][i] + (CURVES[n][i + 1] - CURVES[n][i]) * t;
		return new RainLevels(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10], v[11]);
	}

	static float tier(int level) {
		return TIERS[level];
	}

	float tierAlpha(int level) {
		return alpha / (float) Math.sqrt(Math.max(TIERS[level], 0.5F));
	}
}
