package dev.candela.weather.cloud;

import java.util.Arrays;
import java.util.List;

/**
 * How much of the sun gets through the clouds over each square of ground, as if the sun stood overhead, and how high the
 * cloud that stops it stands. It is made from a list of clouds, each with its own base and top, so nothing here knows of
 * decks. Squares lie in the low wind's frame: drifting moves the whole map and changes nothing in it. Pure: any thread.
 *
 * @param texels two bytes a square: the share of sun, then the height as {@link #encode} has it
 * @param height the usual height of the shading cloud, the plane the squares lie in
 * @param lean   blocks towards the sun a ray climbs a block, as the clouds were laid onto that plane
 */
public record CloudShadeMap(byte[] texels, double originX, double originZ, float average, float height, float lean) {
	public static final int SIDE = 256;
	public static final int TEXEL = 16;
	public static final int SPAN = SIDE * TEXEL;
	/** Places looked at along a square's side: cells are smaller than squares. */
	private static final int FINE = 2;
	private static final int PLACES = SIDE * FINE;
	private static final double STEP = (double) TEXEL / FINE;

	/**
	 * A square piece of cloud.
	 *
	 * @param x     its west edge in the low wind's frame, z its north edge
	 * @param base  world height of its underside
	 * @param moist 0..1
	 * @param cover 0..1: how much of the square it really hides
	 */
	public record Cloud(double x, double z, float size, float base, float top, float moist, float cover) {
		/** Thin cloud lets about three quarters of the sun through, thick or moist cloud about a third. */
		float through() {
			float solid = 0.75F - 0.4F * Math.clamp((top - base) / 24 + 0.4F * moist, 0, 1);
			return 1 - (1 - solid) * cover;
		}
	}

	/** A map around (x, z). Beyond {@code reach} blocks nothing is known: it gets the average. */
	public static CloudShadeMap build(double x, double z, double reach, List<Cloud> clouds) {
		return build(x, z, reach, clouds, 0);
	}

	/**
	 * With a low sun the cloud over a square is not the one that shades it, so each cloud is first moved along the sun
	 * onto one plane, the usual height of the low cloud: its sides smear it, and a lookup is right for any height.
	 */
	public static CloudShadeMap build(double x, double z, double reach, List<Cloud> clouds, float lean) {
		double plane = 0, weight0 = 0;
		for (Cloud cloud : clouds) {
			// The solid low cloud sets the plane; thin upper decks only where there is nothing else.
			double w = cloud.cover() >= 1 ? 1 : 0.001 * cloud.cover();
			plane += w * (cloud.base() + cloud.top()) / 2;
			weight0 += w;
		}
		float usual = weight0 == 0 ? 0 : (float) (plane / weight0);
		double originX = Math.floor(x / TEXEL) * TEXEL - SPAN / 2.0, originZ = Math.floor(z / TEXEL) * TEXEL - SPAN / 2.0;
		float[] through = new float[PLACES * PLACES], stopped = new float[through.length], heights = new float[through.length];
		Arrays.fill(through, 1);
		for (Cloud cloud : clouds) {
			float own = cloud.through(), weight = 1 - own, height = (cloud.base() + cloud.top()) / 2;
			double first = lean * (cloud.base() - usual), last = lean * (cloud.top() - usual);
			double west = cloud.x() - (lean == 0 ? 0 : Math.max(first, last));
			double wide = cloud.size() + Math.abs(last - first);
			int east = place(west + wide - originX), south = place(cloud.z() + cloud.size() - originZ);
			for (int j = place(cloud.z() - originZ); j < south; j++) {
				for (int i = place(west - originX); i < east; i++) {
					int at = j * PLACES + i;
					// Smeared columns of one cloud overlap: the thickest counts, not their product.
					through[at] = lean == 0 ? through[at] * own : Math.min(through[at], own);
					stopped[at] += weight;
					heights[at] += weight * height;
				}
			}
		}
		return squares(originX, originZ, x - originX, z - originZ, reach, through, stopped, heights, usual, lean);
	}

	/** The first place whose middle is at or past this distance from the edge. */
	private static int place(double from) {
		return (int) Math.clamp(Math.ceil(from / STEP - 0.5), 0, PLACES);
	}

	private static CloudShadeMap squares(double originX, double originZ, double x, double z, double reach, float[] through,
			float[] stopped, float[] heights, float plane, float lean) {
		float[] share = new float[SIDE * SIDE], height = new float[share.length];
		double sum = 0;
		int known = 0;
		for (int at = 0; at < share.length; at++) {
			int column = at % SIDE, row = at / SIDE;
			if (Math.hypot((column + 0.5) * TEXEL - x, (row + 0.5) * TEXEL - z) > reach) {
				share[at] = -1;
				continue;
			}
			float w = 0, h = 0;
			for (int k = 0; k < FINE * FINE; k++) {
				int fine = (row * FINE + k / FINE) * PLACES + column * FINE + k % FINE;
				share[at] += through[fine] / (FINE * FINE);
				w += stopped[fine];
				h += heights[fine];
			}
			height[at] = w > 0 ? h / w : Float.NaN;
			sum += share[at];
			known++;
		}
		float average = known == 0 ? 1 : (float) (sum / known);
		mirror(share, height, x, z, reach);
		byte[] texels = new byte[share.length * 2];
		for (int at = 0; at < share.length; at++) {
			boolean unknown = share[at] < 0;
			texels[at * 2] = (byte) Math.round((unknown ? average : share[at]) * 255);
			texels[at * 2 + 1] = encode(unknown || Float.isNaN(height[at]) ? plane : height[at]);
		}
		return new CloudShadeMap(texels, originX, originZ, average, plane, lean);
	}

	/**
	 * Beyond the reach the known pattern goes on, mirrored at the circle, so the breaks reach the horizon with the same
	 * share and no ring.
	 */
	private static void mirror(float[] share, float[] height, double x, double z, double reach) {
		for (int at = 0; at < share.length; at++) {
			if (share[at] >= 0) continue;
			double dx = (at % SIDE + 0.5) * TEXEL - x, dz = (at / SIDE + 0.5) * TEXEL - z;
			double out = Math.hypot(dx, dz);
			double back = Math.max(0, reach - Math.abs((out - reach) % (2 * reach)) - TEXEL);
			int column = (int) Math.floor((x + dx / out * back) / TEXEL), row = (int) Math.floor((z + dz / out * back) / TEXEL);
			if (column < 0 || row < 0 || column >= SIDE || row >= SIDE) continue;
			int from = row * SIDE + column;
			if (share[from] < 0) continue;
			share[at] = share[from];
			height[at] = height[from];
		}
	}

	/** World heights -64..956 in steps of four blocks. */
	private static byte encode(float height) {
		return (byte) Math.clamp(Math.round((height + 64) / 4), 0, 255);
	}

	/** The share of sun at a place; bilinear, the same as the shader's sample. */
	public float at(double x, double z) {
		return sample(x, z, 0) / 255;
	}

	/** The height of the shading cloud at a place. */
	public float heightAt(double x, double z) {
		return sample(x, z, 1) * 4 - 64;
	}

	private float sample(double x, double z, int channel) {
		double u = (x - originX) / TEXEL - 0.5, v = (z - originZ) / TEXEL - 0.5;
		int i = (int) Math.floor(u), j = (int) Math.floor(v);
		float s = (float) (u - i), t = (float) (v - j);
		float north = texel(i, j, channel) * (1 - s) + texel(i + 1, j, channel) * s;
		float south = texel(i, j + 1, channel) * (1 - s) + texel(i + 1, j + 1, channel) * s;
		return north * (1 - t) + south * t;
	}

	private int texel(int i, int j, int channel) {
		return texels[(Math.clamp(j, 0, SIDE - 1) * SIDE + Math.clamp(i, 0, SIDE - 1)) * 2 + channel] & 255;
	}

	/** How far the sample counts at a place; towards the edge the average takes over. */
	float inside(double x, double z) {
		double out = Math.max(Math.abs((x - originX) / SPAN - 0.5), Math.abs((z - originZ) / SPAN - 0.5));
		return 1 - CloudKind.smooth((float) ((out - 0.45) / 0.05));
	}
}
