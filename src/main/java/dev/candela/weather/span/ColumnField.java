package dev.candela.weather.span;

import dev.candela.weather.WindLayer;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.Curves;
import dev.candela.weather.model.Front;
import dev.candela.weather.model.Heights;
import dev.candela.weather.model.Moment;

/** The column values the span map needs, on a world aligned grid of {@value #SPACING} blocks, read bilinearly. */
final class ColumnField {
	static final int SPACING = 48;
	static final int CONDENSATION = 0;
	static final int CAP_SPREAD = 1;
	static final int FREE_SPREAD = 2;
	static final int JET_SPREAD = 3;
	static final int FREE_Y = 4;
	static final int JET_Y = 5;
	static final int GROUND_SPREAD = 6;
	static final int FOG = 7;
	static final int HOLLOW = 8;
	static final int SURROUNDING_Y = 9;
	static final int PRESSURE = 10;
	static final int LIFT = 11;
	static final int DUST = 12;
	static final int SALT = 13;
	static final int GROUND_Y = 14;
	static final int UPSLOPE = 15;
	static final int SHADOW = 16;
	/** The base without the night's cooling of the ground. */
	static final int AIR_BASE = 17;
	/** The cover the climate gives each layer of sheet; the low one is below 0 where there is no measured climate. */
	static final int LOW_COVER = 18;
	static final int MIDDLE_COVER = 19;
	static final int HIGH_COVER = 20;
	/** A front's cloud at each level, and the rain and thunder here. */
	static final int FRONT_LOW = 21;
	static final int FRONT_MIDDLE = 22;
	static final int FRONT_HIGH = 23;
	static final int RAIN = 24;
	static final int THUNDER = 25;
	/** {@link Column#fall}. */
	static final int FALL = 26;
	/** Temperatures and dew points of the levels follow, then their altitudes in blocks. */
	static final int TEMPERATURE = 27;
	static final int DEW_POINT = TEMPERATURE + Column.LEVELS;
	static final int LEVEL_Y = DEW_POINT + Column.LEVELS;
	/** Sea fog that lasts whatever the night's fog does. */
	static final int FOG_BANK = LEVEL_Y + Column.LEVELS;
	/** The jet's wind, which cirrus lies along. */
	static final int JET_X = FOG_BANK + 1;
	static final int JET_Z = JET_X + 1;
	static final int DUST_ALOFT = JET_Z + 1;
	static final int HEATING = DUST_ALOFT + 1;
	private static final int VALUES = HEATING + 1;

	final int side;
	/** The front over the whole window: it depends on time only. */
	final Front front = new Front();
	private final ColumnBuilder builder;
	private final Column column = new Column();
	private final float[] values;
	private int originX;
	private int originZ;
	private double x;
	private double z;
	private int at;
	private double fx;
	private double fz;

	ColumnField(ColumnBuilder builder, int blocks) {
		this.builder = builder;
		side = blocks / SPACING + 3;
		values = new float[side * side * VALUES];
	}

	void fill(Moment moment, int minX, int minZ) {
		originX = Math.floorDiv(minX, SPACING);
		originZ = Math.floorDiv(minZ, SPACING);
		front.at(builder.sources().outlook(), moment.gameTime(), moment.rain(), moment.thunder());
		for (int row = 0; row < side; row++) {
			for (int i = 0; i < side; i++) {
				builder.fill(column, moment, nodeX(i), nodeZ(row));
				store((row * side + i) * VALUES);
			}
		}
	}

	double nodeX(int i) {
		return (originX + i) * (double) SPACING;
	}

	double nodeZ(int row) {
		return (originZ + row) * (double) SPACING;
	}

	/** The wind the high cloud is drawn out along. */
	double stretchAngle(long time) {
		return builder.sources().wind().direction(WindLayer.HIGH, time);
	}

	/** Points {@link #get} at a place inside the filled square. */
	void seek(double x, double z) {
		double u = x / SPACING - originX, v = z / SPACING - originZ;
		int i = Math.clamp((int) Math.floor(u), 0, side - 2);
		int row = Math.clamp((int) Math.floor(v), 0, side - 2);
		at = (row * side + i) * VALUES;
		fx = u - i;
		fz = v - row;
	}

	double get(int value) {
		int index = at + value, down = index + side * VALUES;
		double near = values[index] + (values[index + VALUES] - values[index]) * fx;
		double far = values[down] + (values[down + VALUES] - values[down]) * fx;
		return near + (far - near) * fz;
	}

	/** Temperature at a world height, at the place last sought. */
	double temperature(double y) {
		int i = 0;
		while (i < Column.LEVELS - 2 && y > get(LEVEL_Y + i + 1)) i++;
		double low = get(LEVEL_Y + i), high = get(LEVEL_Y + i + 1);
		double t = Math.clamp((y - low) / Math.max(1e-6, high - low), 0, 1);
		return get(TEMPERATURE + i) + (get(TEMPERATURE + i + 1) - get(TEMPERATURE + i)) * t;
	}

	double node(int i, int row, int value) {
		return values[(row * side + i) * VALUES + value];
	}

	private void store(int to) {
		set(to, CONDENSATION, Heights.blocks(column.condensation));
		set(to, AIR_BASE, Heights.blocks(column.airBase));
		set(to, CAP_SPREAD, spread(Column.CAP));
		set(to, FREE_SPREAD, spread(Column.FREE));
		set(to, JET_SPREAD, spread(Column.JET));
		set(to, DUST_ALOFT, column.dustAloft);
		set(to, JET_X, column.windX[Column.JET]);
		set(to, JET_Z, column.windZ[Column.JET]);
		set(to, FREE_Y, Heights.blocks(column.altitude[Column.FREE]));
		set(to, JET_Y, Heights.blocks(Math.min(column.altitude[Column.JET], column.tropopause)));
		set(to, GROUND_SPREAD, column.groundSpread);
		set(to, FOG, column.fog);
		set(to, FOG_BANK, column.fogBank);
		set(to, HOLLOW, column.hollow);
		set(to, SURROUNDING_Y, column.surroundingY);
		set(to, PRESSURE, column.pressure);
		set(to, HEATING, column.heating);
		set(to, LOW_COVER, column.measured ? column.lowCover : -1);
		set(to, MIDDLE_COVER, column.middleCover);
		set(to, HIGH_COVER, column.highCover);
		set(to, FRONT_LOW, column.frontLow);
		set(to, FRONT_MIDDLE, column.frontMiddle);
		set(to, FRONT_HIGH, column.frontHigh);
		set(to, RAIN, column.rain);
		set(to, THUNDER, column.thunder);
		set(to, FALL, column.fall);
		set(to, LIFT, column.lift);
		set(to, DUST, column.dust);
		set(to, SALT, column.salt);
		set(to, GROUND_Y, column.groundY);
		set(to, UPSLOPE, column.upslope);
		set(to, SHADOW, column.shadow);
		for (int level = 0; level < Column.LEVELS; level++) {
			set(to, TEMPERATURE + level, column.temperature[level]);
			set(to, DEW_POINT + level, column.dewPoint[level]);
			set(to, LEVEL_Y + level, Heights.blocks(column.altitude[level]));
		}
	}

	private double spread(int level) {
		return column.temperature[level] - column.dewPoint[level];
	}

	private void set(int to, int value, double amount) {
		values[to + value] = (float) amount;
	}
}
