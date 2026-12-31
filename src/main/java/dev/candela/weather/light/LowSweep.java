package dev.candela.weather.light;

/**
 * The sweep for a low light. Straight rays are followed from the light's side, one level apart, and each box mixes the
 * two that pass it, so a shadow hundreds of blocks long stays as sharp as it started.
 */
final class LowSweep {
	private final LightGrid grid;
	private final int side, levels;
	/** Per ray: the share still coming, the density where it last was and where it is now. */
	private final float[] light, last, now;

	LowSweep(LightGrid grid) {
		this.grid = grid;
		side = grid.side();
		levels = grid.levels();
		// A ray rises less than a level a column, so no more than these cross the window.
		light = new float[levels + side + 2];
		last = new float[light.length];
		now = new float[light.length];
	}

	/** {@code rise} is in levels a column, below 1; negative when the light comes from below. */
	void sweep(float rise, int east, float length, float[] density, float[] share, float[] outside) {
		for (int row = 0; row < side; row++) row(row * levels * side, rise, east, length, density, share, outside);
	}

	private void row(int start, float rise, int east, float length, float[] density, float[] share, float[] outside) {
		// Ray r stands at level r - base - rise * travelled.
		int base = rise < 0 ? (int) Math.ceil(-rise * (side - 1)) : 0;
		int first = 0, end = -1;
		for (int i = 0; i < side; i++) {
			int column = east > 0 ? side - 1 - i : i;
			float shift = -rise * i - base;
			int whole = (int) Math.floor(shift);
			// Every ray stands the same part above a level.
			float part = shift - whole;
			int low = Math.max(0, -1 - whole), high = Math.min(light.length - 1, levels - whole);
			densities(start + column, low, high, whole, part, density);
			for (int ray = low; ray <= high; ray++) {
				float here = now[ray];
				if (ray >= first && ray <= end) {
					light[ray] = LightSweep.dim(light[ray], here + last[ray], length);
				} else {
					// A new ray: from the window's side it carries the mean, from above or below full light.
					float enters = i == 0 ? outside[Math.clamp(ray + whole, 0, levels - 1)] : 1;
					light[ray] = LightSweep.dim(enters, here + here, length * 0.5F);
				}
				last[ray] = here;
			}
			first = low;
			end = high;
			write(start + column, whole, part, share);
		}
	}

	/** The density each ray has reached in this column. */
	private void densities(int at, int low, int high, int whole, float part, float[] density) {
		for (int ray = low; ray <= high; ray++) {
			int level = ray + whole;
			float below = density[at + Math.clamp(level, 0, levels - 1) * side];
			float above = density[at + Math.clamp(level + 1, 0, levels - 1) * side];
			now[ray] = below + (above - below) * part;
		}
	}

	private void write(int at, int whole, float part, float[] share) {
		// A box lies between two rays, the same part apart all the way up.
		int ray = part > 0 ? -whole - 1 : -whole;
		float t = part > 0 ? 1 - part : 0;
		for (int level = 0; level < levels; level++) {
			int a = Math.max(0, ray + level);
			share[at + level * side] = light[a] + (light[a + 1] - light[a]) * t;
		}
	}
}
