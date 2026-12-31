package dev.candela.weather.model;

/**
 * The air above one place: temperature, dew point and wind at six levels, linear between them. Altitudes are metres
 * above the sea, temperatures in Celsius, winds in blocks per second. Reused: the builder overwrites it.
 */
public final class Column {
	public static final int LEVELS = 6;
	public static final int SURFACE = 0;
	public static final int MIXED = 1;
	public static final int CAP = 2;
	public static final int FREE = 3;
	public static final int UPPER = 4;
	public static final int JET = 5;

	public final double[] altitude = new double[LEVELS];
	public final double[] temperature = new double[LEVELS];
	public final double[] dewPoint = new double[LEVELS];
	public final double[] windX = new double[LEVELS];
	public final double[] windZ = new double[LEVELS];

	/** -1 low to 1 high, the front included. */
	public double pressure;
	public double mixedDepth;
	/** Whether the measured climate made this column; then the cover of its three layers, low with the cumulus. */
	public boolean measured;
	public double lowCover;
	public double middleCover;
	public double highCover;
	/** 0..1 how readily cumulus forms under this sky: less with little low cloud, and over water. */
	public double heapShare;
	/** 0..1 rain and thunder here: the game's, or the simulation's own where it decides. */
	public double rain;
	public double thunder;
	/**
	 * The rain that falls at this very place, over 1 where a windward slope adds to the hardest: {@link #rain} with the windward and lee share, none over dry land. The
	 * one answer for the rain grid, the sky's map, what is drawn and what the game asks.
	 */
	public double fall;
	/** 0..1 cloud a front brings here at each level. */
	public double frontLow;
	public double frontMiddle;
	public double frontHigh;
	/** Km the air at the boundary layer, 700, 500 and jet levels has lately been lifted (+) or has sunk. */
	public final double[] motion = new double[4];
	/** Share of hours with rain here. */
	public double wetShare;
	/** Strength of the lid above the mixed layer, in degrees. */
	public double capStrength;
	/** Altitude where rising air saturates. */
	public double condensation;
	/** The surface temperature the sky is made from, without the steps of the ground under it. */
	public double skySurface;
	/** The same without the ground's cooling at night. */
	public double airBase;
	public double freezing;
	public double tropopause;
	/** 0..1 air forced up a windward slope, and 0..1 rain shadow behind a ridge. */
	public double lift;
	public double shadow;
	/** 0..1 windward wetness of rising land. */
	public double upslope;
	/** 0..1 how much water the air has come over. */
	public double moisture;
	/** 0..1 sun heating under this sky. */
	public double heating;
	/** 0..1 how favourable the last night was for fog. */
	public double fog;
	/** 0..1 sea fog that the hour of the night does not rule. */
	public double fogBank;
	/** What the land here does to a heap that stands over it: below 1 it fades, above 1 it swells. */
	public double heapLand = 1;

	/** 0..1 fog at the ground now, the height of its top in blocks above ground, and where it moves in blocks a second. */
	public double fogAmount;
	/** 0..1 cloud lying on lifted ground, apart from fog. */
	public double hillCloud;
	/** The thicker of fog and hill cloud as condensed water at the ground, g/m3: what it looks as thick as. */
	public double fogWater;
	public double fogHeight;
	public double fogDriftX;
	public double fogDriftZ;
	/** Haze at the ground as extinction per block, the dust part of it, and its colour. */
	public double haze;
	public double hazeDust;
	public double hazeRed;
	public double hazeGreen;
	public double hazeBlue;

	/** Ground height and the mean height of the land around, in blocks. */
	public double groundY;
	public double surroundingY;
	/** 0..1 how far below its surroundings the place lies. */
	public double hollow;
	/** Degrees between air and dew point right at the ground, wet soil, water, trees and spray counted. */
	public double groundSpread;
	/** 0..1 dust of a far desert in the air a few thousand metres up. */
	public double dustAloft;
	/** 0..1 dry dust and sea or waterfall salt in the low air. */
	public double dust;
	public double salt;

	/**
	 * What mountains make of an amount of rain, as a factor: up to 2.2 windward, down to 0.3 in the lee. Never zero, so it moves rain
	 * about and does not decide whether it falls.
	 */
	public static double rainShare(double upslope, double shadow) {
		return Math.clamp(1 + 1.05 * upslope - 0.8 * shadow, 0.3, 2.2);
	}

	/** 0..1 relative humidity at the ground. */
	public double relativeHumidity() {
		return AirOptics.humidity(temperature[SURFACE], temperature[SURFACE] - groundSpread);
	}

	/** Temperature at an altitude. */
	public double temperatureAt(double metres) {
		return at(temperature, metres);
	}

	public double dewPointAt(double metres) {
		return at(dewPoint, metres);
	}

	public double windXAt(double metres) {
		return at(windX, metres);
	}

	public double windZAt(double metres) {
		return at(windZ, metres);
	}

	private double at(double[] values, double metres) {
		int i = 0;
		while (i < LEVELS - 2 && metres > altitude[i + 1]) i++;
		double t = Math.clamp((metres - altitude[i]) / (altitude[i + 1] - altitude[i]), 0, 1);
		return Curves.lerp(values[i], values[i + 1], t);
	}
}
