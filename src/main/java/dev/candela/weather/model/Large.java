package dev.candela.weather.model;

import dev.candela.weather.SkyWind;
import dev.candela.weather.Steering;
import dev.candela.weather.WeatherNoise;
import dev.candela.weather.WindLayer;
import java.util.Arrays;

/**
 * The large flow at one moment: pressure from the rings, the wind round its highs and lows, and the fronts that hang on
 * the lows. Ask with {@link #at}; the fields hold the answer. Reused and not safe to share between threads.
 */
public final class Large {
	public static final int NONE = 0, WARM = 1, COLD = 2, OCCLUDED = 3;
	/** Blocks between bands across the wind, and of one ring place along it. */
	private static final double BAND = 12000;
	private static final double PLACE = 5000;
	/** Wind round a low, blocks a second for each block of slope of p. */
	private static final double GRADIENT = 22000;
	private static final double FASTEST = 14;
	/** The bands are independent: their slope against each other counts this much, so winds blow against the drift too. */
	private static final double ACROSS = 3;
	/** Km the air is lifted at each level by a warm front and by a cold front's line, and sinks behind it. */
	static final double[] WARM_KM = {0.9, 1.3, 1.4, 1.5};
	private static final double[] LINE_KM = {0.9, 1.4, 1.4, 1.2};
	static final double[] BEHIND_KM = {0.2, 1, 1.1, 0.8};
	/** Ticks over which the change of pressure and of a low's depth is taken. */
	private static final int PAST = 1000;
	/** The bands wander across the wind, so that no place keeps its distance to a storm track: a band every 24 days, */
	private static final double DRIFT = BAND / (24 * 24000);
	/** with a slow swing of three sines on top: blocks, and ticks each. */
	private static final double[] SWING = {1300, 1000, 700};
	private static final double[] PERIOD = {19 * 24000, 11 * 24000, 7 * 24000};
	/** How long before they are reached the next bands' rings are made. */
	private static final int AHEAD = 2 * 24000;
	/** Bands to each side whose lows are listed, and whose rings are made: one more than the winds round those lows read. */
	private static final int LISTED = 3;
	private static final int MADE = LISTED + 3;

	/** About -2 deep low to 2 strong high, and its change over the last {@link #PAST} ticks. */
	public double p;
	public double change;
	/** The wind of the pressure's slope, to add to the steering wind, and the direction the slope falls in. */
	public double windX;
	public double windZ;
	public double inwardX;
	public double inwardZ;
	/** That wind before it is held at {@link #FASTEST}: for the sea alone. */
	public double fullX;
	public double fullZ;
	/** Degrees warmer or colder by the sector of a low, and radians the wind is turned by its fronts. */
	public double warmth;
	public double turn;
	/** 0..1 cloud the fronts bring at each level, lifting of air, storm and clearing behind. */
	public double high;
	public double mid;
	public double low;
	public double lift;
	public double storm;
	public double clearing;
	/** Km the fronts have lately lifted the air at each level, and let it sink. */
	public final double[] up = new double[4];
	public final double[] down = new double[4];
	/** 0..1 just ahead of a cold front, and just behind it. */
	public double stream;
	public double slot;
	/** The nearest front, blocks to it (positive: it is yet to come), and 0..1 how far its low is closing. */
	public int front;
	public double frontDistance;
	public double stage;
	/** 0..1 cloud that has been over the ground long enough to keep it cool, and the strength of the nearest front. */
	public double shade, strength;

	private final Steering steering;
	/** Whether the time before tick 0 has its history, and the wind that goes with it. */
	private final boolean history;
	private final SkyWind air;
	/** Which side of a low the warm air is on. */
	private final double side;
	private final Band[] bands = new Band[8];
	private long uses;
	private long time = Long.MIN_VALUE;
	private double offsetAlong;
	private double offsetPast;
	private final double[] phase = new double[SWING.length];
	private double wander;
	private double wanderPast;
	private double wanderAhead;
	private int warmed = Integer.MIN_VALUE;

	/** One band's ring now and a little earlier, and its lows. */
	private static final class Band {
		int number = Integer.MIN_VALUE;
		long time;
		long used;
		final double[] now = new double[Ring.PLACES];
		final double[] past = new double[Ring.PLACES];
		/** Place along the ring, 0..1 depth and 0..1 closing of each low. */
		final double[][] lows = new double[Ring.PLACES][3];
		int count;
	}

	public Large(Steering steering) {
		this(steering, false);
	}

	/** {@code past}: before tick 0 with the rings' history, for the sea's look-back alone; else as at tick 0. */
	public Large(Steering steering, boolean past) {
		this.steering = steering;
		history = past;
		air = past ? steering.withPast() : steering;
		side = (steering.seed() & 1) == 0 ? 1 : -1;
		for (int i = 0; i < bands.length; i++) bands[i] = new Band();
		for (int i = 0; i < phase.length; i++) {
			phase[i] = (WeatherNoise.hash(steering.seed(), i, 0x42414E44) >>> 11) * 0x1.0p-53 * Math.PI * 2;
		}
	}

	public Large at(long now, double x, double z) {
		if (now != time) {
			time = now;
			offsetAlong = air.offsetX(WindLayer.MID, now) * steering.alongX
					+ air.offsetZ(WindLayer.MID, now) * steering.alongZ;
			offsetPast = air.offsetX(WindLayer.MID, now - PAST) * steering.alongX
					+ air.offsetZ(WindLayer.MID, now - PAST) * steering.alongZ;
			wander = wander(now);
			wanderPast = wander(now - PAST);
			wanderAhead = wander(now + AHEAD);
		}
		double along = x * steering.alongX + z * steering.alongZ - offsetAlong;
		double fixed = z * steering.alongX - x * steering.alongZ;
		int next = (int) Math.floor((fixed - wanderAhead) / BAND);
		if (next != warmed) {
			warmed = next;
			for (int band = next - 1; band <= next + 2; band++) steering.warm(band, now + AHEAD);
		}
		double across = fixed - wander;
		double v = across / BAND;
		int first = (int) Math.floor(v);
		double f = v - first;
		// Cubic across the bands, so that the pressure slopes there everywhere and the wind has every direction.
		Band under = band(first - 1), one = band(first), two = band(first + 1), over = band(first + 2);
		double s = along / PLACE;
		int i = (int) Math.floor(s);
		double part = s - i;
		double a = Ring.along(under.now, i, part), b = Ring.along(one.now, i, part);
		double c = Ring.along(two.now, i, part), d = Ring.along(over.now, i, part);
		p = -(cubic(a, b, c, d, f) - 2.3) / 3.6;
		// The same place a little earlier, so that the change holds what the wind carries in.
		double then = (s * PLACE + offsetAlong - offsetPast) / PLACE;
		int j = (int) Math.floor(then);
		double before = then - j;
		double was = (fixed - wanderPast) / BAND;
		int old = (int) Math.floor(was);
		change = p + (cubic(Ring.along(band(old - 1).past, j, before), Ring.along(band(old).past, j, before),
				Ring.along(band(old + 1).past, j, before), Ring.along(band(old + 2).past, j, before), was - old) - 2.3) / 3.6;
		// The slope along the wind and across it, per block.
		double ahead = cubic(slope(under.now, i, part), slope(one.now, i, part), slope(two.now, i, part),
				slope(over.now, i, part), f);
		double slopeAlong = -ahead / 3.6 / PLACE;
		double slopeAcross = -(cubic(a, b, c, d, f + 0.02) - cubic(a, b, c, d, f - 0.02)) / 0.04 / 3.6 / BAND * ACROSS;
		double slopeX = slopeAlong * steering.alongX - slopeAcross * steering.alongZ;
		double slopeZ = slopeAlong * steering.alongZ + slopeAcross * steering.alongX;
		// A strong high is calm at its heart. Lows turn the way that brings their cold air round behind them.
		double grip = side * GRADIENT * (1 - 0.85 * Curves.smooth(0.3, 1.4, p));
		windX = fullX = grip * slopeZ;
		windZ = fullZ = -grip * slopeX;
		double round = Math.sqrt(windX * windX + windZ * windZ);
		if (round > FASTEST) {
			windX *= FASTEST / round;
			windZ *= FASTEST / round;
		}
		double steep = Math.sqrt(slopeX * slopeX + slopeZ * slopeZ) + 1.0e-9;
		double much = Curves.smooth(0, 1.0e-4, steep);
		inwardX = -slopeX / steep * much;
		inwardZ = -slopeZ / steep * much;
		warmth = turn = high = mid = low = lift = storm = clearing = stage = stream = slot = shade = strength = 0;
		front = NONE;
		Arrays.fill(up, 0);
		Arrays.fill(down, 0);
		frontDistance = Double.MAX_VALUE;
		fronts(one, along, across - first * BAND);
		fronts(two, along, across - (first + 1) * BAND);
		return this;
	}

	/**
	 * The lows of the seven bands round a place at a tick, each as x, z and 0..1 depth in {@code out}, on the turn of its
	 * ring nearest the place; returns how many. {@code out} holds 7 x 18 lows at most.
	 */
	public int lows(long now, double x, double z, double[] out) {
		at(now, x, z);
		double along = x * steering.alongX + z * steering.alongZ;
		int here = (int) Math.floor((z * steering.alongX - x * steering.alongZ - wander) / BAND);
		// A ring steps through the world's whole age when it is made: off this thread, a band before it is read.
		for (int number = here - MADE; number <= here + MADE; number++) steering.warm(number, now + AHEAD);
		double around = Ring.PLACES * PLACE;
		int count = 0;
		for (int number = here - LISTED; number <= here + LISTED; number++) {
			Band band = band(number);
			double fixed = number * BAND + wander;
			for (int n = 0; n < band.count; n++) {
				double apart = band.lows[n][0] * PLACE + offsetAlong - along;
				double near = along + apart - around * Math.floor(apart / around + 0.5);
				out[count * 3] = near * steering.alongX - fixed * steering.alongZ;
				out[count * 3 + 1] = near * steering.alongZ + fixed * steering.alongX;
				out[count * 3 + 2] = band.lows[n][1];
				count++;
			}
		}
		return count;
	}

	/** Blocks the bands have moved across the wind. */
	private double wander(long ticks) {
		double moved = DRIFT * ticks;
		for (int i = 0; i < SWING.length; i++) moved += SWING[i] * StrictMath.sin(Math.PI * 2 * ticks / PERIOD[i] + phase[i]);
		return moved;
	}

	/** Between {@code b} and {@code c}, smooth in its slope too. */
	private static double cubic(double a, double b, double c, double d, double f) {
		return b + 0.5 * f * (c - a + f * (2 * a - 5 * b + 4 * c - d + f * (3 * (b - c) + d - a)));
	}

	private static double slope(double[] state, int i, double f) {
		return (Ring.along(state, i, f + 0.02) - Ring.along(state, i, f - 0.02)) / 0.04;
	}

	private Band band(int number) {
		for (Band band : bands) {
			if (band.number == number && band.time == time) {
				band.used = ++uses;
				return band;
			}
		}
		// The one longest unused: never one this question already holds.
		Band band = bands[0];
		for (Band other : bands) {
			if (other.used < band.used) band = other;
		}
		band.used = ++uses;
		band.number = number;
		band.time = time;
		Ring ring = steering.ring(number);
		if (history) {
			ring.history(time, band.now);
			ring.history(time - PAST, band.past);
			band.count = ring.pastLows(time, band.lows);
		} else {
			ring.state(time, band.now);
			ring.state(time - PAST, band.past);
			band.count = ring.lows(time, band.lows);
		}
		return band;
	}

	private void fronts(Band band, double along, double across) {
		double w = side * across;
		double envelope = Curves.smooth(-3000, 0, w) * (1 - Curves.smooth(5000, 8000, w));
		if (envelope <= 0) return;
		double around = Ring.PLACES * PLACE;
		double warmSide = Math.max(0, w);
		for (int n = 0; n < band.count; n++) {
			double[] found = band.lows[n];
			double dx = along - found[0] * PLACE;
			dx -= around * Math.floor(dx / around + 0.5);
			if (dx < -15000 || dx > 16000) continue;
			double a = found[1] * envelope, closing = found[2];
			// Blocks each front is from the place: the warm one ahead of the low, the cold one trailing.
			double warm = dx - 1500 - 0.3 * warmSide;
			double cold = dx + 0.8 * warmSide;
			cold += (warm - cold) * closing * (1 - Curves.smooth(0, 4000, warmSide));
			double veil = (1 - Curves.smooth(8000, 10000, warm)) * Curves.smooth(-1500, 0, warm);
			double deck = (1 - Curves.smooth(5500, 7000, warm)) * Curves.smooth(-800, 0, warm);
			double rainy = (1 - Curves.smooth(3500, 5000, warm)) * Curves.smooth(-500, 0, warm);
			high = Math.max(high, a * veil);
			mid = Math.max(mid, a * deck);
			low = Math.max(low, a * rainy);
			lift = Math.max(lift, a * (1 - Curves.smooth(1000, 7000, warm)) * Curves.smooth(-600, 300, warm));
			double sector = (1 - Curves.smooth(-300, 300, warm)) * Curves.smooth(-300, 300, cold);
			double behind = (1 - Curves.smooth(-450, 450, cold)) * Curves.smooth(-8000, -3000, cold);
			low = Math.max(low, 0.5 * a * sector);
			double line = 1 - Curves.smooth(500, 1200, Math.abs(cold));
			// The lift of the levels aloft fades slower than cloud and rain: a passing front must not step it.
			double past = Curves.smooth(0, 3000, -cold);
			double rise = cold > 0 ? 1 - Curves.smooth(500, 2200, cold) : 1 - past;
			double sheet = (1 - Curves.smooth(4500, 7500, warm)) * Curves.smooth(-1400, 0, warm);
			double haze = (1 - Curves.smooth(8000, 10000, warm)) * Curves.smooth(-1700, 0, warm);
			double anvil = 1 - Curves.smooth(1000, 2500, Math.abs(cold));
			// Ice cloud streams ahead of a cold front; the air that rose at the front sinks behind it.
			double icy = 1 - (cold > 0 ? Curves.smooth(1000, 2500, cold) : past);
			double sinking = past * (1 - Curves.smooth(4000, 10000, -cold));
			// Falling rain dampens the low air, so its lift is felt further from either front than the levels above.
			double damped = (1 - Curves.smooth(3500, 5000, warm)) * Curves.smooth(-1200, 400, warm);
			double wedge = 1 - Curves.smooth(0, 2000, Math.abs(cold));
			for (int i = 0; i < up.length; i++) {
				double shape = i == 0 ? damped : i == 3 ? haze : sheet;
				up[i] = Math.max(up[i], a * WARM_KM[i] * shape);
				up[i] = Math.max(up[i], a * LINE_KM[i] * (i == 0 ? wedge : i == 3 ? icy : rise));
				down[i] = Math.max(down[i], a * BEHIND_KM[i] * sinking);
			}
			up[0] = Math.max(up[0], 0.1 * a * sector);
			shade = Math.max(shade, a * (1 - Curves.smooth(3000, 8000, warm)) * Curves.smooth(-2500, 0, warm));
			shade = Math.max(shade, a * (1 - Curves.smooth(500, 2500, Math.abs(cold))));
			high = Math.max(high, a * anvil);
			mid = Math.max(mid, 0.8 * a * line);
			low = Math.max(low, a * line);
			lift = Math.max(lift, a * (1 - Curves.smooth(300, 1800, Math.abs(cold))));
			storm = Math.max(storm, 0.8 * a * line);
			clearing = Math.max(clearing, a * Curves.smooth(-4000, -2500, cold) * (1 - Curves.smooth(-1500, -600, cold)));
			stream = Math.max(stream, a * Curves.smooth(0, 800, cold) * (1 - Curves.smooth(2200, 3200, cold)));
			slot = Math.max(slot, a * Curves.smooth(1900, 3300, -cold) * (1 - Curves.smooth(3600, 5000, -cold)));
			warmth += a * (4 * sector - 5 * behind);
			double coming = Curves.smooth(-200, 200, warm) * (1 - Curves.smooth(3000, 7000, warm));
			// The wind swings within a few hundred blocks of the cold front, faster than its weather comes and goes.
			double swung = (1 - Curves.smooth(-350, 350, cold)) * Curves.smooth(-8000, -3000, cold);
			turn += a * Math.toRadians(100 * swung - 30 * coming) * side;
			double[] apart = {warm, cold};
			for (int which = 0; which < 2; which++) {
				if (a < 0.1 || Math.abs(apart[which]) > 8000 || Math.abs(apart[which]) >= Math.abs(frontDistance)) continue;
				front = Math.abs(warm - cold) < 500 ? OCCLUDED : which == 0 ? WARM : COLD;
				frontDistance = apart[which];
				stage = closing;
				strength = a;
			}
		}
	}
}
