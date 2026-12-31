package dev.candela.render;

import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

/**
 * What the HDR output shows while a calibration screen is open: the values under test, the pattern of the step, its
 * square in framebuffer pixels and the peak the display is told. Nothing here is saved.
 */
public record CalibrationPreview(int paperWhite, int peakNits, int uiNits, int shadowLevel, int step,
		int x, int y, int side, int metadataPeak) {
	public static final int BLACK = 1, PEAK = 2;

	/** A screen that calibrates. */
	public interface Source {
		CalibrationPreview calibrationPreview();
	}

	/** Side of a square covering 10% of a picture, the window size HDR peak brightness is rated at. */
	public static int side(int width, int height) {
		return (int) Math.min(Math.round(Math.sqrt(0.1 * width * height)), Math.min(width, height));
	}

	static @Nullable CalibrationPreview current() {
		var gui = Minecraft.getInstance().gui;
		return gui.overlay() == null && gui.screen() instanceof Source source ? source.calibrationPreview() : null;
	}
}
