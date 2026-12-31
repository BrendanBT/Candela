package dev.candela.distant.mesh;

import net.minecraft.util.Mth;

/** The colours of distant faces. */
final class Paint {
	/** Colours this close are treated as equal, which merges far more surface than it costs in accuracy. */
	static final int TOP_MASK = 0xF8F8F8;
	/** Coarser than the tops, so that neighbouring walls do not stripe. */
	static final int SIDE_MASK = 0xF0F0F0;
	static final int EARTH = 0x866043;
	static final int BARK = 0x5E4A30;

	private Paint() {
	}

	/** Coarser cells get coarser colours, so that far more of them join into one face. */
	static int snap(int color, int step, int mask) {
		if (step == 1 || step == 2 && mask == SIDE_MASK) {
			return color & mask;
		}
		int unit = mask == TOP_MASK ? 16 : 32;
		// Cutting off darkens by half a step on average; coarse cells must darken no more and no less than fine ones.
		int bias = mask == TOP_MASK ? 4 : 8;
		int snapped = 0;
		for (int shift = 0; shift < 24; shift += 8) {
			snapped |= Math.clamp((color >> shift & 255) - bias + unit / 2 & -unit, 0, 248) << shift;
		}
		return snapped;
	}

	/** Real water is transparent, which makes it a little darker and less blue than its own colour. */
	static int deep(int color) {
		return (color >> 16 & 255) * 235 / 255 << 16 | (color >> 8 & 255) * 238 / 255 << 8 | (color & 255) * 224 / 255;
	}

	/** The green rim of a turf block and the earth behind the plants; real steps are darker in their corners. */
	static int rim(int color, int height) {
		float tall = height / 48.0F;
		int earth = mix(EARTH, color, Mth.clampedLerp(tall, 0.25F, 0.1F));
		return mix(0, earth, Mth.clampedLerp(tall, 0.74F, 0.9F));
	}

	static int mix(int from, int to, float amount) {
		int mixed = 0;
		for (int shift = 0; shift < 24; shift += 8) {
			mixed |= Math.round(Mth.lerp(amount, from >> shift & 255, to >> shift & 255)) << shift;
		}
		return mixed;
	}
}
