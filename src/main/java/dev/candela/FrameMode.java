package dev.candela;

import java.util.Locale;

/** AUTO only starts generating frames when there is a target to meet. */
public enum FrameMode {
	AUTO(1), OFF(1), FSR(2), DLSS_2X(2), DLSS_3X(3), DLSS_4X(4), DLSS_5X(5), DLSS_6X(6), DLSS_7X(7), DLSS_8X(8);

	public final int multiplier;

	FrameMode(int multiplier) {
		this.multiplier = multiplier;
	}

	public boolean dlss() {
		return this != FSR && multiplier > 1;
	}

	public static FrameMode dlss(int multiplier) {
		for (FrameMode mode : values()) {
			if (mode.dlss() && mode.multiplier == multiplier) {
				return mode;
			}
		}
		throw new IllegalArgumentException("Unsupported multiplier " + multiplier);
	}

	static FrameMode parse(String value) {
		return switch (value.trim().toLowerCase(Locale.ROOT)) {
			case "true" -> FSR;
			case "false" -> OFF;
			default -> {
				try {
					yield valueOf(value.trim().toUpperCase(Locale.ROOT));
				} catch (IllegalArgumentException ignored) {
					yield AUTO;
				}
			}
		};
	}
}
