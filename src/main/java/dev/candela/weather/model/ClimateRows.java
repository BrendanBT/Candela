package dev.candela.weather.model;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The measured year of each biome, written by docs/work/research/climate_rows.py. A place's climate is {@link #VALUES}
 * numbers: means and daily harmonics, so that places can be mixed once and asked about any moment.
 */
public final class ClimateRows {
/** Where the temperature and the depression lie among a row's values. */
	private static final int[] AIR = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 34, 35};
		/** A row's own numbers, before the extras the land round it adds. */
	private static final int OWN_VALUES = 43;
	/** Where the temperature and depression the ground feels are, and those of a mountain row's own times its share. */
	private static final int GROUND = OWN_VALUES;
	private static final int SUMMIT = GROUND + AIR.length;
	/** Its usual height and a share of 1 for a mountain row, 0 otherwise; blends of rows blend all three. */
	private static final int USUAL = SUMMIT + AIR.length;
	private static final int SHARE = USUAL + 1;
	/** 1 for a biome that has rain or snow, 0 for a dry one; blended, the share of the land that has. */
	public static final int RAINS = SHARE + 1;
	/**
	 * How strong the sources of the air's dryness are, from air.txt: what the boundary layer adds to the measured
	 * depression, the depression of the free and the upper air, and what fog adds to the night's spread.
	 */
	public static final int AIR_D0 = RAINS + 1;
	public static final int AIR_U1 = AIR_D0 + 1;
	public static final int AIR_U2 = AIR_U1 + 1;
	public static final int AIR_FOG = AIR_U2 + 1;
	public static final int VALUES = AIR_FOG + 1;
	/** Where the daily curves start in a place's values: a mean and two harmonics each. */
	private static final int DEPRESSION = 6;
	public static final int COVER = 11;
	private static final int LOW = 16;
	private static final int WIND = 21;
	private static final int FOG = 26;
	/** The share of hours under a fifth and over four fifths of cloud. */
	public static final int CLEAR = 31;
	public static final int OVERCAST = 32;
	private static final int WET = 33;
	/** The year's second harmonic, for winters and summers that do not mirror each other. */
	private static final int HALF_YEAR = 34;
	/** The hours' share of rain, and the months' rain against the year's. */
	private static final int WET_HOURS = 36;
	private static final int WET_YEAR = 41;
	/** The daily values from here to before this one are those of the sky's cover. */
	public static final int SKY_END = 21;
	static final double YEAR = 2304000;
	private static final double LAPSE = 6.5;

	private static final float[] TABLE;
	/** The game's temperature and downfall of each row, and its flags: it rains, ocean, forest, mountain. */
	private static final float[] GAME;
	private static final String[] FLAGS;
	private static final Map<String, Integer> IDS = new HashMap<>();
	/** The row of places nothing is known about yet. */
	public static final int PLAINS;

	static {
		List<float[]> values = new ArrayList<>();
		List<String[]> heads = new ArrayList<>();
		try (InputStream in = ClimateRows.class.getResourceAsStream("/assets/candela/climate/rows.txt");
				BufferedReader text = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
			for (String line = text.readLine(); line != null; line = text.readLine()) {
				String[] part = line.split(" ");
				if (part[0].equals("id")) {
					IDS.put(part[1], Integer.parseInt(part[2]));
				} else {
					heads.add(part);
					values.add(row(text, Float.parseFloat(part[4])));
					values.get(values.size() - 1)[CLEAR] = Float.parseFloat(part[5]);
					values.get(values.size() - 1)[OVERCAST] = Float.parseFloat(part[6]);
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		TABLE = new float[values.size() * VALUES];
		air();
		GAME = new float[values.size() * 2];
		FLAGS = new String[values.size()];
		for (int i = 0; i < values.size(); i++) {
			float[] row = values.get(i);
			System.arraycopy(row, 0, TABLE, i * VALUES, OWN_VALUES);
			GAME[2 * i] = Float.parseFloat(heads.get(i)[1]);
			GAME[2 * i + 1] = Float.parseFloat(heads.get(i)[2]);
			FLAGS[i] = heads.get(i)[3];
			for (int n = 0; n < AIR.length; n++) TABLE[i * VALUES + GROUND + n] = row[AIR[n]];
			TABLE[i * VALUES + RAINS] = heads.get(i)[3].contains("p") ? 1 : 0;
			// Summits, slopes, peaks, windswept hills, meadow and the groves: their air is the lowland's, lifted.
			if (heads.get(i)[3].contains("m") && Float.parseFloat(heads.get(i)[4]) > 100) {
				for (int n = 0; n < AIR.length; n++) TABLE[i * VALUES + SUMMIT + n] = row[AIR[n]];
				TABLE[i * VALUES + SHARE] = 1;
				TABLE[i * VALUES + USUAL] = Float.parseFloat(heads.get(i)[4]);
			}
		}
		PLAINS = IDS.get("minecraft:plains");
	}

	private ClimateRows() {
	}

	/** The source strengths, one line of four numbers for each row, in the rows' order. */
	private static void air() {
		try (InputStream in = ClimateRows.class.getResourceAsStream("/assets/candela/climate/air.txt");
				BufferedReader text = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
			for (int row = 0; row * VALUES < TABLE.length; row++) {
				double[] strengths = curve(text);
				for (int i = 0; i < strengths.length; i++) TABLE[row * VALUES + AIR_D0 + i] = (float) strengths[i];
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** One row from its nine curves, temperature brought from the usual ground height to the sea. */
	private static float[] row(BufferedReader text, float height) throws IOException {
		double[] months = curve(text), rain = curve(text), cover = curve(text), temperature = curve(text);
		double[] humidity = curve(text), low = curve(text), wind = curve(text), wet = curve(text), fog = curve(text);
		float[] row = new float[OWN_VALUES];
		double[] apart = new double[24];
		for (int hour = 0; hour < 24; hour++) {
			double t = temperature[hour];
			double g = Math.log(Math.clamp(humidity[hour], 0.02, 1)) + 17.625 * t / (243.04 + t);
			apart[hour] = t - 243.04 * g / (17.625 - g);
		}
		double mean = 0, cos = 0, sin = 0;
		for (int month = 0; month < 12; month++) {
			mean += months[month] / 12;
			cos += months[month] * Math.cos(Math.PI * month / 6) / 6;
			sin += months[month] * Math.sin(Math.PI * month / 6) / 6;
		}
		double twice = 0, across = 0;
		for (int month = 0; month < 12; month++) {
			twice += months[month] * Math.cos(Math.PI * month / 3) / 6;
			across += months[month] * Math.sin(Math.PI * month / 3) / 6;
		}
		// Measured from the first harmonic's peak, which moves to the game's.
		double turned = 2 * Math.atan2(sin, cos) - Math.atan2(across, twice) - Math.PI;
		double size = Math.sqrt(twice * twice + across * across);
		row[HALF_YEAR] = (float) (size * Math.cos(turned));
		row[HALF_YEAR + 1] = (float) (size * Math.sin(turned));
		row[0] = (float) (mean + LAPSE * Heights.metres(height) / 1000);
		// The game's warmest season is every row's warmest month.
		row[1] = (float) Math.sqrt(cos * cos + sin * sin);
		harmonics(temperature, row, 1);
		harmonics(apart, row, DEPRESSION);
		harmonics(cover, row, COVER);
		harmonics(low, row, LOW);
		harmonics(wind, row, WIND);
		harmonics(fog, row, FOG);
		for (double share : wet) row[WET] += (float) (share / wet.length);
		harmonics(wet, row, WET_HOURS);
		double total = 0, wetCos = 0, wetSin = 0;
		for (int month = 0; month < 12; month++) {
			total += rain[month] / 12;
			wetCos += rain[month] * Math.cos(Math.PI * month / 6) / 6;
			wetSin += rain[month] * Math.sin(Math.PI * month / 6) / 6;
		}
		// Told against the warmest month, which falls on the game's.
		double warmest = Math.atan2(sin, cos), x = wetCos / Math.max(1, total), y = wetSin / Math.max(1, total);
		row[WET_YEAR] = (float) (x * Math.cos(warmest) + y * Math.sin(warmest));
		row[WET_YEAR + 1] = (float) (y * Math.cos(warmest) - x * Math.sin(warmest));
		return row;
	}

	private static double[] curve(BufferedReader text) throws IOException {
		String[] part = text.readLine().split(" ");
		double[] values = new double[part.length];
		for (int i = 0; i < part.length; i++) values[i] = Double.parseDouble(part[i]);
		return values;
	}

	/** Mean and two harmonics of 24 hourly values, from {@code at}. The temperature's mean slot holds the year's swing. */
	private static void harmonics(double[] hours, float[] row, int at) {
		for (int hour = 0; hour < 24; hour++) {
			double angle = Math.PI * hour / 12;
			if (at != 1) row[at] += (float) (hours[hour] / 24);
			row[at + 1] += (float) (hours[hour] * Math.cos(angle) / 12);
			row[at + 2] += (float) (hours[hour] * Math.sin(angle) / 12);
			row[at + 3] += (float) (hours[hour] * Math.cos(2 * angle) / 12);
			row[at + 4] += (float) (hours[hour] * Math.sin(2 * angle) / 12);
		}
	}

	/**
	 * Gives every tile's climate its air from the lowland round it: the sky's blurred wide, the ground's narrowly, both
	 * without the mountain rows. {@code blur} smooths a line of numbers of each tile.
	 */
	public static void mix(float[] tiles, int count, Blur blur) {
		float[] plains = new float[VALUES];
		copy(PLAINS, plains, 0);
		int n = AIR.length, per = n + 1;
		float[] wide = new float[count * per];
		for (int tile = 0; tile < count; tile++) {
			int at = tile * VALUES;
			wide[tile * per + n] = 1 - tiles[at + SHARE];
			for (int i = 0; i < n; i++) wide[tile * per + i] = tiles[at + GROUND + i] - tiles[at + SUMMIT + i];
		}
		float[] narrow = wide.clone();
		for (int i = 0; i < per; i++) {
			blur.smooth(wide, i, per, true);
			blur.smooth(narrow, i, per, false);
		}
		for (int tile = 0; tile < count; tile++) {
			int at = tile * VALUES;
			for (int i = 0; i < n; i++) {
				// Far from all lowland the air is a plain's; the ground goes by the sky's where no lowland is near.
				float far = wide[tile * per + n], near = narrow[tile * per + n];
				tiles[at + AIR[i]] = towards(plains[AIR[i]], wide[tile * per + i], far);
				tiles[at + GROUND + i] = towards(tiles[at + AIR[i]], narrow[tile * per + i], near);
			}
		}
	}

	/** From another value to the mean of the lowland in reach, wholly once that is half of what is there. */
	private static float towards(float from, float sum, float lowland) {
		return lowland > 0 ? (float) (from + (sum / lowland - from) * Curves.smooth(0, 0.5, lowland)) : from;
	}

	/** Smooths the numbers at {@code from}, {@code from + stride} and so on, one for each tile. */
	public interface Blur {
		void smooth(float[] values, int from, int stride, boolean wide);
	}

	/**
	 * The air the ground feels, in the places of a row: the lowland's, going over to a mountain row's own as the ground
	 * rises from y 90 to the height that biome usually has.
	 */
	public static void ground(float[] c, double height, float[] out) {
		double share = c[SHARE];
		double much = share > 1.0e-3 ? share * Math.clamp((height - 90) / Math.max(1, c[USUAL] / share - 90), 0, 1) : 0;
		for (int n = 0; n < AIR.length; n++) {
			double low = c[GROUND + n];
			out[AIR[n]] = (float) (share > 1.0e-3 ? low + (c[SUMMIT + n] / share - low) * much : low);
		}
	}

	public static int count() {
		return FLAGS.length;
	}

	/** Puts a row's values at {@code at}. */
	public static void copy(int row, float[] out, int at) {
		System.arraycopy(TABLE, row * VALUES, out, at, VALUES);
	}

	/** Adds a share of a row, for mixing rows. */
	public static void add(int row, float share, float[] out) {
		for (int i = 0; i < VALUES; i++) out[i] += share * TABLE[row * VALUES + i];
	}

	/** The row of a biome id; -1 for one that takes the land around it, null for one not in the table. */
	public static Integer of(String id) {
		return IDS.get(id);
	}

	/** The row nearest to a biome the table does not name. */
	public static int nearest(double temperature, double downfall, boolean rains, boolean ocean, boolean forest,
										boolean mountain) {
		int best = 0;
		double least = Double.MAX_VALUE;
		for (int row = 0; row < FLAGS.length; row++) {
			double t = temperature - GAME[2 * row], d = downfall - GAME[2 * row + 1];
			double apart = t * t + d * d;
			if (rains != FLAGS[row].contains("p")) apart += 1;
			if (ocean != FLAGS[row].contains("o")) apart += 0.5;
			if (forest != FLAGS[row].contains("f")) apart += 0.1;
			if (mountain != FLAGS[row].contains("m")) apart += 0.1;
			if (apart < least) {
				least = apart;
				best = row;
			}
		}
		return best;
	}

	private static double daily(float[] c, int at, double hour) {
		double angle = Math.PI * hour / 12;
		double cos = StrictMath.cos(angle), sin = StrictMath.sin(angle);
		return c[at] + c[at + 1] * cos + c[at + 2] * sin + c[at + 3] * (cos * cos - sin * sin) + c[at + 4] * 2 * sin * cos;
	}

	/** Hour of the day, 0 to 24, of a day time: 0 there is six in the morning. */
	public static double hour(long dayTime) {
		return (Math.floorMod(dayTime, 24000L) / 1000.0 + 6) % 24;
	}

	/** Temperature at sea level. */
	public static double temperature(float[] c, long time, double hour) {
		double angle = Math.PI * hour / 12;
		double cos = StrictMath.cos(angle), sin = StrictMath.sin(angle);
		double year = Math.PI * 2 * Math.floorMod(time, (long) YEAR) / YEAR;
		return c[0] + c[1] * StrictMath.sin(year) + c[HALF_YEAR] * StrictMath.cos(2 * year)
				- c[HALF_YEAR + 1] * StrictMath.sin(2 * year) + c[2] * cos + c[3] * sin
				+ c[4] * (cos * cos - sin * sin) + c[5] * 2 * sin * cos;
	}

	/** Degrees between temperature and dew point. */
	public static double depression(float[] c, double hour) {
		return Math.max(0.3, daily(c, DEPRESSION, hour));
	}

	public static double cover(float[] c, double hour) {
		return Math.clamp(daily(c, COVER, hour), 0, 1);
	}

	public static double low(float[] c, double hour) {
		return Math.clamp(daily(c, LOW, hour), 0, 1);
	}

	/** Metres a second. */
	public static double wind(float[] c, double hour) {
		return Math.max(0, daily(c, WIND, hour));
	}

	/** Share of hours with fog. */
	public static double fog(float[] c, double hour) {
		return Math.max(0, daily(c, FOG, hour));
	}

	/** Share of the time it rains, at a month and hour. */
	public static double wet(float[] c, long time, double hour) {
		// The angle from the warmest month, which is a quarter into the game's year.
		double month = Math.PI * 2 * (Math.floorMod(time, (long) YEAR) / YEAR - 0.25);
		double season = 1 + c[WET_YEAR] * StrictMath.cos(month) + c[WET_YEAR + 1] * StrictMath.sin(month);
		return Math.clamp(daily(c, WET_HOURS, hour) * Math.max(0.1, season), 0, 0.9);
	}

	public static double wet(float[] c) {
		return c[WET];
	}
}
