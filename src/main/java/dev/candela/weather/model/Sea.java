package dev.candela.weather.model;

import dev.candela.weather.SkyWind;
import dev.candela.weather.Steering;
import dev.candela.weather.WindLayer;
import dev.candela.weather.wind.FixedWind;
import java.util.Arrays;
import java.util.function.DoubleBinaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * The open sea as a pure function of the wind, how long it has blown, the water it blew over and the lows: nodes
 * {@value #SPACING} blocks apart, keyframes {@value #KEY} ticks of the weather clock apart. A node is {@value #VALUES}
 * numbers: the energy (height squared) of the wind's waves by the heading they travel to, then of the swell from
 * {@value #SWELL}, the wind in blocks a second and the swell's period in seconds. Until {@link #settle}d the last is each
 * swell's period times its energy, summed, so that nodes can be blended. Not safe to share between threads.
 */
public final class Sea {
	public static final int SPACING = 512, KEY = 100;
	/** Nodes to a side of a {@link Frame}. */
	public static final int SIDE = 5;
	public static final int HEADINGS = 8, SWELL = 8, SPEED = 16, PERIOD = 17, VALUES = 18;
	/** Ticks back over which the wind is looked at. */
	private static final int[] SPANS = {1200, 1900, 3000, 4700, 7400, 11600, 18200, 28000};

	/** One keyframe: the nodes from node ({@code x}, {@code z}), row by row. */
	public record Frame(long time, int x, int z, float[] nodes) {
		/** The node at a place in blocks, between the four round it; beyond the frame, as at its edge. */
		public void sample(double px, double pz, float[] out) {
			blend(px, pz, out);
			settle(out);
		}

		/** As {@link #sample}, not yet settled: for blending further. */
		public void blend(double px, double pz, float[] out) {
			double u = Math.clamp(px / SPACING - x, 0, SIDE - 1), v = Math.clamp(pz / SPACING - z, 0, SIDE - 1);
			int column = Math.min((int) u, SIDE - 2), row = Math.min((int) v, SIDE - 2);
			float east = (float) (u - column), south = (float) (v - row);
			int at = (row * SIDE + column) * VALUES, down = at + SIDE * VALUES;
			for (int i = 0; i < VALUES; i++) {
				float near = nodes[at + i] + (nodes[at + VALUES + i] - nodes[at + i]) * east;
				float far = nodes[down + i] + (nodes[down + VALUES + i] - nodes[down + i]) * east;
				out[i] = near + (far - near) * south;
			}
		}
	}

	private final SkyWind wind;
	/** The wind with its history before tick 0, for looking back. */
	private final SkyWind back;
	private final Fetch fetch;
	/** With lows, the wind on the water over each span, and at this moment. */
	private final @Nullable PastWind past;
	private final @Nullable Large here;
	private final @Nullable Swell swell;

	/**
	 * {@code large}: where the lows come from, or null where {@code wind} is the wind on the water itself, without swell.
	 * {@code water}: the share of water far off at a place in blocks, as known now: none of it is kept.
	 */
	public Sea(SkyWind wind, @Nullable Steering large, DoubleBinaryOperator water) {
		this.wind = wind;
		back = wind instanceof Steering own ? own.withPast() : wind;
		fetch = new Fetch(water);
		past = large == null ? null : new PastWind(back, large);
		here = large == null ? null : new Large(large);
		swell = large == null ? null : new Swell(back, large, water);
	}

	/**
	 * The significant height in blocks of the sea a wind of {@code speed} blocks a second raises in {@code seconds} over
	 * {@code reach} blocks of water.
	 */
	public static double height(double speed, double seconds, double reach) {
		if (speed < 0.01) return 0;
		double age = 9.81 * 72 * seconds / (68.8 * speed), square = speed * speed;
		double grown = 0.000163 * square * Math.sqrt(age * Math.sqrt(age));
		return Math.min(0.0224 * square, Math.min(0.000511 * speed * Math.sqrt(75 * reach), grown));
	}

	/** Seconds between the crests of a sea of this height. */
	public static double period(double height) {
		return 5 * Math.sqrt(height);
	}

	/** The simulated wind on the water at a tick and place: x and z in blocks a second. {@code flow} is asked anew. */
	public static void ground(SkyWind wind, Large flow, long time, double x, double z, double[] out) {
		SurfaceWind.at(wind, flow, time, x, z, out);
	}

	/** Shares {@code energy} among the eight headings from {@code from} in {@code out}, smoothly round that of (x, z). */
	public static void spread(double x, double z, double energy, double[] out, int from) {
		double turn = StrictMath.atan2(z, x) / (Math.PI / 4);
		int i = (int) Math.floor(turn + 0.5);
		double off = turn - i;
		out[from + (i - 1 & 7)] += energy * 0.5 * (0.5 - off) * (0.5 - off);
		out[from + (i & 7)] += energy * (0.75 - off * off);
		out[from + (i + 1 & 7)] += energy * 0.5 * (0.5 + off) * (0.5 + off);
	}

	/** Makes a node's last value its swell's period, 1 with no swell: after all blending, once. */
	public static void settle(float[] node) {
		double energy = 0;
		for (int i = SWELL; i < SWELL + HEADINGS; i++) energy += node[i];
		node[PERIOD] = energy > 0 ? (float) (node[PERIOD] / energy) : 1;
	}

	/** The {@link #SIDE} by {@link #SIDE} nodes from node ({@code x}, {@code z}) at a tick. */
	public Frame frame(long time, int x, int z) {
		if (swell != null) swell.refresh();
		float[] nodes = new float[SIDE * SIDE * VALUES];
		for (int i = 0; i < SIDE * SIDE; i++) work(time, x + i % SIDE, z + i / SIDE, nodes, i * VALUES);
		return new Frame(time, x, z, nodes);
	}

	/** Node ({@code x}, {@code z}) at a tick of the weather clock, into {@code out} from {@code from}. */
	public void node(long now, int x, int z, float[] out, int from) {
		if (swell != null) swell.refresh();
		work(now, x, z, out, from);
	}

	/** One of the nodes of a keyframe, which see the same land. */
	private void work(long now, int x, int z, float[] out, int from) {
		FixedWind.Velocity steady = FixedWind.get();
		double[] reach = fetch.at(x, z), sum = new double[VALUES], upwind = new double[HEADINGS];
		double[] blown = new double[2];
		double highest = 0, weights = 0;
		for (int i = 0; i < SPANS.length; i++) {
			double east, south, seconds;
			if (steady != null) {
				east = steady.x();
				south = steady.z();
				seconds = SPANS[SPANS.length - 1] / 20.0;
			} else {
				long since = now - SPANS[i];
				seconds = (now - since) / 20.0;
				if (past != null) {
					past.mean(since, now, x, z, blown);
					east = blown[0];
					south = blown[1];
				} else {
					east = (wind.offsetX(WindLayer.LOW, now) - back.offsetX(WindLayer.LOW, since)) / seconds;
					south = (wind.offsetZ(WindLayer.LOW, now) - back.offsetZ(WindLayer.LOW, since)) / seconds;
				}
			}
			double speed = Math.sqrt(east * east + south * south), height = 0;
			Arrays.fill(upwind, 0);
			spread(-east, -south, 1, upwind, 0);
			for (int n = 0; n < HEADINGS; n++) height += upwind[n] * height(speed, seconds, reach[n]);
			// The higher a span's sea, by far the more its heading counts.
			double weight = height * height * height * height;
			spread(east, south, weight, sum, 0);
			weights += weight;
			highest = Math.max(highest, height);
		}
		for (int n = 0; n < HEADINGS; n++) sum[n] *= weights > 0 ? highest * highest / weights : 0;
		double east = steady != null ? steady.x() : wind.velocityX(WindLayer.LOW, now);
		double south = steady != null ? steady.z() : wind.velocityZ(WindLayer.LOW, now);
		if (here != null && steady == null) {
			SurfaceWind.at(wind, here, now, x * (double) SPACING, z * (double) SPACING, blown);
			east = blown[0];
			south = blown[1];
		}
		sum[SPEED] = Math.sqrt(east * east + south * south);
		sum[PERIOD] = swell != null && steady == null ? swell.add(now, x, z, sum) : 0;
		for (int i = 0; i < VALUES; i++) out[from + i] = (float) sum[i];
	}
}
