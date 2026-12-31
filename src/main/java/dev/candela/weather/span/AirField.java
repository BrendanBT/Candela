package dev.candela.weather.span;

import dev.candela.weather.model.AirOptics;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.Curves;
import dev.candela.weather.model.Moment;

/**
 * The content of the air beside the span map: a short height profile above the ground on each column of the
 * {@value ColumnField#SPACING} block grid, a few bytes a point.
 */
public final class AirField {
	/** Heights of the profile above the ground, in blocks. */
	private static final int[] HEIGHTS = {0, 4, 9, 16, 28, 48, 90, 170, 300};
	private static final int HUMIDITY = 0;
	private static final int WATER = 1;
	private static final int DUST = 2;
	private static final int SALT = 3;
	private static final int RAIN = 4;
	private static final int SNOW = 5;
	private static final int VALUES = 6;
	/** How much of the rain under a cell stays in the air as mist that dims. */
	private static final float MIST = 0.45F;

	private final int side;
	private final byte[] values;
	private final float[] ground;
	private final float[] aloft;
	private final FogShape fog = new FogShape();
	private double originX;
	private double originZ;

	AirField(int side) {
		this.side = side;
		values = new byte[side * side * HEIGHTS.length * VALUES];
		ground = new float[side * side];
		aloft = new float[side * side];
	}

	void fill(ColumnField field, SpanMap map, Moment moment) {
		originX = field.nodeX(0);
		originZ = field.nodeZ(0);
		for (int row = 0; row < side; row++) {
			for (int i = 0; i < side; i++) {
				double x = field.nodeX(i), z = field.nodeZ(row);
				field.seek(x, z);
				int node = row * side + i;
				ground[node] = (float) field.get(ColumnField.GROUND_Y);
				int cell = map.cell(x, z);
				aloft[node] = (float) field.get(ColumnField.DUST_ALOFT);
				fog.at(field, moment, ground[node]);
				profile(field, node, cell < 0 ? 0 : MIST * map.rain(cell), moment);
			}
		}
	}

	private void profile(ColumnField field, int node, double falling, Moment moment) {
		double groundSpread = field.get(ColumnField.GROUND_SPREAD);
		double base = field.get(ColumnField.CONDENSATION);
		for (int h = 0; h < HEIGHTS.length; h++) {
			double y = ground[node] + HEIGHTS[h];
			int level = 0;
			while (level < Column.LEVELS - 2 && y > field.get(ColumnField.LEVEL_Y + level + 1)) level++;
			double low = field.get(ColumnField.LEVEL_Y + level), high = field.get(ColumnField.LEVEL_Y + level + 1);
			double t = Math.clamp((y - low) / (high - low), 0, 1);
			double temperature = Curves.lerp(field.get(ColumnField.TEMPERATURE + level),
					field.get(ColumnField.TEMPERATURE + level + 1), t);
			double dew = Curves.lerp(field.get(ColumnField.DEW_POINT + level), field.get(ColumnField.DEW_POINT + level + 1), t);
			double spread = Curves.lerp(groundSpread, temperature - dew, Curves.smooth(0, 36, HEIGHTS[h]));
			// Rain moistens the air it falls through.
			spread *= 1 - 0.6 * falling;
			double inFog = fog.cover * fog.density
					* Curves.smooth(fog.baseY - 4, fog.baseY, y) * (1 - Curves.smooth(fog.topY - 4, fog.topY + 4, y));
			// The low haze thins out above the mixed air.
			double mixed = 1 - Curves.smooth(30, 200, HEIGHTS[h]);
			double below = y < base + 12 ? falling : 0;
			int at = (node * HEIGHTS.length + h) * VALUES;
			values[at + HUMIDITY] = unorm(AirOptics.humidity(spread, 0));
			values[at + WATER] = unorm(inFog);
			values[at + DUST] = unorm(field.get(ColumnField.DUST) * mixed * (1 - field.get(ColumnField.RAIN)));
			values[at + SALT] = unorm(field.get(ColumnField.SALT) * mixed);
			values[at + RAIN] = unorm(temperature > 0 ? below : 0);
			values[at + SNOW] = unorm(temperature > 0 ? 0 : below);
		}
	}

	/** Blends the profile around a point. Heights are taken above the blended ground. */
	public void sample(double x, double y, double z, AirSample out) {
		double u = Math.clamp((x - originX) / ColumnField.SPACING, 0, side - 1.001);
		double v = Math.clamp((z - originZ) / ColumnField.SPACING, 0, side - 1.001);
		int i = (int) u, row = (int) v;
		double fx = u - i, fz = v - row;
		int node = row * side + i;
		double floor = Curves.lerp(Curves.lerp(ground[node], ground[node + 1], fx),
				Curves.lerp(ground[node + side], ground[node + side + 1], fx), fz);
		double above = Math.clamp(y - floor, 0, HEIGHTS[HEIGHTS.length - 1]);
		int h = 0;
		while (h < HEIGHTS.length - 2 && above > HEIGHTS[h + 1]) h++;
		double fy = (above - HEIGHTS[h]) / (HEIGHTS[h + 1] - HEIGHTS[h]);
		out.dustAloft = (float) Curves.lerp(Curves.lerp(aloft[node], aloft[node + 1], fx),
				Curves.lerp(aloft[node + side], aloft[node + side + 1], fx), fz);
		out.humidity = read(node, h, HUMIDITY, fx, fy, fz);
		out.water = read(node, h, WATER, fx, fy, fz);
		out.dust = read(node, h, DUST, fx, fy, fz);
		out.salt = read(node, h, SALT, fx, fy, fz);
		out.rain = read(node, h, RAIN, fx, fy, fz);
		out.snow = read(node, h, SNOW, fx, fy, fz);
		out.extinction = (float) AirOptics.extinction(out.humidity, out.water, out.dust, out.salt, out.rain, out.snow);
		out.warmth = (float) AirOptics.warmth(out.extinction, out.water, out.dust);
	}

	private float read(int node, int h, int value, double fx, double fy, double fz) {
		double near = Curves.lerp(point(node, h, value, fy), point(node + 1, h, value, fy), fx);
		double far = Curves.lerp(point(node + side, h, value, fy), point(node + side + 1, h, value, fy), fx);
		return (float) Curves.lerp(near, far, fz);
	}

	private double point(int node, int h, int value, double fy) {
		int at = (node * HEIGHTS.length + h) * VALUES + value;
		return Curves.lerp((values[at] & 255) / 255.0, (values[at + VALUES] & 255) / 255.0, fy);
	}

	private static byte unorm(double value) {
		return (byte) Math.round(Math.clamp(value, 0, 1) * 255);
	}
}
