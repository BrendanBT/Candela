package dev.candela;

/** How large the world is drawn compared to the window. The upscaler rebuilds the rest from earlier frames. */
public enum Upscaling {
	OFF(1.0F),
	NATIVE(1.0F),
	ULTRA_QUALITY(1.0F / 1.3F),
	QUALITY(1.0F / 1.5F),
	BALANCED(1.0F / 1.7F),
	PERFORMANCE(0.5F),
	ULTRA_PERFORMANCE(1.0F / 3.0F);

	public final float scale;

	Upscaling(float scale) {
		this.scale = scale;
	}
}
