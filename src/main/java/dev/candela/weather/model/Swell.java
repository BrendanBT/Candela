package dev.candela.weather.model;

import dev.candela.weather.SkyWind;
import dev.candela.weather.Steering;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.DoubleBinaryOperator;

/**
 * The waves the simulated lows have sent out, as they arrive at a node. A low sends a train of waves every
 * {@value #EVERY} ticks; the trains of one storm are a chain, and count as high as the strongest of them. Not safe to
 * share between threads.
 */
final class Swell {
	/** Ticks between two trains of a low, and how many keys before and after the last one are looked at. */
	private static final int EVERY = 3000;
	private static final int BACK = 22;
	private static final int AHEAD = 5;
	/** Ticks a train takes to come and to go, and after which it is no longer followed. */
	private static final double PASSING = 6000;
	private static final double LONGEST = 54000;
	/** Seconds a storm stands over one piece of water. */
	private static final double STANDS = 350;
	/** The lowest sea in blocks that still sends waves. */
	private static final double LOWEST = 0.01;
	/** A low's wind is met this far from its middle, and its waters this far round. */
	private static final int WINDS = 3000;
	private static final int WATERS = 750;
	/** Blocks at which half the energy is left. */
	private static final double SPREADING = 955;
	/** Blocks from the middle within which the waves are the wind's own sea, and beyond which they are all swell. */
	private static final double INSIDE = 750;
	private static final double OUTSIDE = 3000;
	/** Blocks a storm moves at most from one train to the next. */
	private static final double STEP = 5000;

	/** One low as it was at one moment: its middle and the height of the sea it raises on open water. */
	private record Low(int x, int z, double height) {
	}

	/** A low's waves on their way to a node: the way they go, the tick they arrive, their height there from open water. */
	private record Train(Low low, double dx, double dz, double arrival, double height) {
	}

	private record Key(long time, int x, int z) {
	}

	private record Place(int x, int z) {
	}

	private final SkyWind wind;
	private final DoubleBinaryOperator water;
	/** One to list the lows, one for the winds round them, so that neither loses its bands to the other. */
	private final Large lister;
	private final Large gauge;
	private final double[] found = new double[7 * 18 * 3];
	/** The trains each node hears at each key, and each low worked out once: from the wind alone. */
	private final Map<Key, Train[]> heard = Fetch.recent(2048);
	private final Map<Key, Low> lows = Fetch.recent(4096);
	/** The share of water round each low, for one keyframe only: the land known may change. */
	private final Map<Place, Double> wet = new HashMap<>();
	/** Of the storm being summed. */
	private final double[] shares = new double[Sea.HEADINGS];

	Swell(SkyWind wind, Steering large, DoubleBinaryOperator water) {
		this.wind = wind;
		this.water = water;
		lister = new Large(large, true);
		gauge = new Large(large, true);
	}

	/** Looks at the water anew from now on: before every keyframe. */
	void refresh() {
		wet.clear();
	}

	/** Adds the swell at node ({@code x}, {@code z}) to its headings in {@code out}; returns energy times period, summed. */
	double add(long now, int x, int z, double[] out) {
		long last = Math.floorDiv(now, EVERY), first = last - BACK;
		Train[][] trains = new Train[(int) (last + AHEAD - first) + 1][];
		for (int i = 0; i < trains.length; i++) trains[i] = sent((first + i) * EVERY, x, z);
		double periods = 0;
		for (int i = 0; i < trains.length; i++) {
			for (int j = 0; j < trains[i].length; j++) {
				if (i == 0 || same(trains[i], j, trains[i - 1]) < 0) periods += storm(now, trains, i, j, out);
			}
		}
		return periods;
	}

	/** Adds the storm whose first train is {@code j} of key {@code i}: as high as its strongest train is now. */
	private double storm(long now, Train[][] trains, int i, int j, double[] out) {
		Arrays.fill(shares, 0);
		double highest = 0, weights = 0, periods = 0;
		Train before = null, train = trains[i][j];
		while (train != null) {
			int next = i + 1 < trains.length ? same(trains[i], j, trains[i + 1]) : -1;
			Train after = next < 0 ? null : trains[i + 1][next];
			double height = height(now, before, train, after);
			// The higher a train, by far the more its heading and period count.
			double weight = height * height * height * height;
			if (weight > 0) {
				Sea.spread(train.dx, train.dz, weight, shares, 0);
				weights += weight;
				periods += weight * Sea.period(train.low.height);
				highest = Math.max(highest, height);
			}
			before = train;
			train = after;
			i++;
			j = next;
		}
		if (weights <= 0) return 0;
		double energy = highest * highest;
		for (int n = 0; n < shares.length; n++) out[Sea.SWELL + n] += energy * shares[n] / weights;
		return energy * periods / weights;
	}

	/** A train's height at a tick. It stays until half way to its neighbours' arrivals, so that a storm leaves no gap. */
	private double height(long now, Train before, Train train, Train after) {
		double from = train.arrival, to = train.arrival;
		if (before != null) {
			double middle = (before.arrival + train.arrival) / 2;
			from = Math.min(from, middle);
			to = Math.max(to, middle);
		}
		if (after != null) {
			double middle = (train.arrival + after.arrival) / 2;
			from = Math.min(from, middle);
			to = Math.max(to, middle);
		}
		double present = Math.clamp(1 - Math.max(0, Math.max(from - now, now - to)) / PASSING, 0, 1);
		return present > 0 ? present * train.height * wet(train.low) : 0;
	}

	/** Which of {@code others} is the same storm as {@code trains[j]}: each the other's nearest, and not too far; or -1. */
	private static int same(Train[] trains, int j, Train[] others) {
		int near = nearest(others, trains[j].low);
		if (near < 0 || apart(trains[j].low, others[near].low) >= STEP * STEP) return -1;
		return nearest(trains, others[near].low) == j ? near : -1;
	}

	private static int nearest(Train[] trains, Low low) {
		int nearest = -1;
		double least = Double.MAX_VALUE;
		for (int i = 0; i < trains.length; i++) {
			double apart = apart(trains[i].low, low);
			if (apart < least) {
				least = apart;
				nearest = i;
			}
		}
		return nearest;
	}

	/** Blocks between two lows, squared. */
	private static double apart(Low one, Low other) {
		double dx = (double) one.x - other.x, dz = (double) one.z - other.z;
		return dx * dx + dz * dz;
	}

	private Train[] sent(long time, int x, int z) {
		Key key = new Key(time, x, z);
		Train[] sent = heard.get(key);
		if (sent != null) return sent;
		double px = x * (double) Sea.SPACING, pz = z * (double) Sea.SPACING;
		int count = lister.lows(time, px, pz, found), kept = 0;
		sent = new Train[count];
		for (int i = 0; i < count; i++) {
			// To the block, so that every node works the same low out the same.
			int lx = (int) Math.round(found[i * 3]), lz = (int) Math.round(found[i * 3 + 1]);
			double depth = found[i * 3 + 2];
			Low low = lows.computeIfAbsent(new Key(time, lx, lz), at -> raised(time, lx, lz, depth));
			if (low.height < LOWEST) continue;
			double dx = px - lx, dz = pz - lz, distance = Math.sqrt(dx * dx + dz * dz);
			// Waves travel at three quarters of their period in blocks a second.
			double travel = distance / (0.75 * Sea.period(low.height)) * 20;
			if (travel > LONGEST) continue;
			double height = low.height * Math.sqrt(SPREADING / (SPREADING + distance))
					* Curves.smooth(INSIDE, OUTSIDE, distance) * Math.clamp((LONGEST - travel) / PASSING, 0, 1);
			sent[kept++] = new Train(low, dx, dz, time + travel, height);
		}
		sent = Arrays.copyOf(sent, kept);
		heard.put(key, sent);
		return sent;
	}

	/** The sea a low raises on open water while it stands over it. */
	private Low raised(long time, int x, int z, double depth) {
		double[] blown = new double[2];
		double most = 0;
		for (int i = 0; i < 4; i++) {
			SurfaceWind.at(wind, gauge, time, x + (i == 0 ? WINDS : i == 1 ? -WINDS : 0),
					z + (i == 2 ? WINDS : i == 3 ? -WINDS : 0), blown);
			most = Math.max(most, Math.sqrt(blown[0] * blown[0] + blown[1] * blown[1]));
		}
		return new Low(x, z, depth * Sea.height(most, STANDS, Fetch.OPEN));
	}

	/** 0..1: how much of a low stands over water, by its middle and eight places round it. */
	private double wet(Low low) {
		return wet.computeIfAbsent(new Place(low.x, low.z), at -> {
			double sum = water(at.x, at.z);
			for (double[] way : Fetch.WAYS) sum += water(at.x + way[0] * WATERS, at.z + way[1] * WATERS);
			return sum / 9;
		});
	}

	private double water(double x, double z) {
		return Math.clamp(water.applyAsDouble(x, z), 0, 1);
	}
}
