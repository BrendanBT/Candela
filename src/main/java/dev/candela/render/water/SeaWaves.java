package dev.candela.render.water;

import dev.candela.weather.WeatherNoise;
import dev.candela.weather.model.Sea;
import java.util.Arrays;

/**
 * The simulated sea as a list of travelling waves, summed here as in include/surf.glsl: each system's energies by
 * heading go to waves of the two nearest lengths. Method: a sum of sines with a second harmonic for sharper crests, and
 * the speed of waves over deep water. No Minecraft types.
 */
public final class SeaWaves {
	/** The longest list; surf.glsl has as many places. */
	public static final int MOST = 40;
	/** The wind's sea, the swell, and one more; each has waves of its own, so that two of one length add as energies. */
	static final int SYSTEMS = 3;
	private static final int BINS = 10, HEADINGS = Sea.HEADINGS;
	/** Blocks between crests in the shortest bin, and from bin to bin. */
	private static final double SHORTEST = 6, RATIO = 1.75;
	/** A wave's height for the root of its energy, so that four standard deviations are the sea's height. */
	private static final double HEIGHT = 0.35;
	/** Steepest height for a wave's length, and what is taken off, so that waves fade in from nothing. */
	private static final double STEEPEST = 0.071, LEAST = 0.0005;
	/** By system, bin and heading: radians a block along x and z, radians a second, phase at zero, steepest height. */
	private static final double[] EAST, SOUTH, TURN, START, TOP;

	static {
		int count = SYSTEMS * BINS * HEADINGS;
		EAST = new double[count];
		SOUTH = new double[count];
		TURN = new double[count];
		START = new double[count];
		TOP = new double[count];
		for (int i = 0; i < count; i++) {
			int row = i / HEADINGS, heading = i % HEADINGS, system = row / BINS, bin = row % BINS;
			double length = SHORTEST * Math.pow(RATIO, bin) * (0.94 + 0.12 * random(row, heading, 0));
			double angle = Math.toRadians(360.0 / HEADINGS * heading + 12 * (random(row, heading, 1) - 0.5));
			double k = 2 * Math.PI / length;
			EAST[i] = k * Math.cos(angle);
			SOUTH[i] = k * Math.sin(angle);
			TURN[i] = Math.sqrt(9.81 * k);
			START[i] = 2 * Math.PI * random(row, heading, 2);
			TOP[i] = STEEPEST * length;
		}
	}

	/** Each wave: radians a block along x and z, phase at the camera, height. */
	public final double[] kx = new double[MOST], kz = new double[MOST], phase = new double[MOST], a = new double[MOST];
	/** Where the waves of each system end. */
	public final int[] end = new int[SYSTEMS];
	private double atX, atZ, seconds;

	/** 0 to 1; {@code row} is the bin plus ten times the system. */
	private static double random(int row, int heading, int which) {
		return (WeatherNoise.hash(0x5EA, row, 3L * heading + which) >>> 40) / (double) (1 << 24);
	}

	/** The bin of a length in blocks, between two of them a fraction. */
	public static double bin(double length) {
		return Math.clamp(Math.log(length / SHORTEST) / Math.log(RATIO), 0.0, BINS - 1.0);
	}

	/** Empties the list, for a camera at a place in blocks and a time in seconds. */
	public void begin(double x, double z, double t) {
		atX = x;
		atZ = z;
		seconds = t;
		Arrays.fill(end, 0);
	}

	/** Adds a system, in their order: the roots of its eight energies from {@code from}, and its bin. */
	public void add(int system, double[] root, int from, double b) {
		int low = Math.min((int) b, BINS - 2);
		double turn = Math.PI / 2 * (b - low);
		int count = add(system, low, root, from, Math.cos(turn), end[system]);
		count = add(system, low + 1, root, from, Math.sin(turn), count);
		Arrays.fill(end, system, SYSTEMS, count);
	}

	private int add(int system, int bin, double[] root, int from, double share, int count) {
		for (int heading = 0; heading < HEADINGS; heading++) {
			int i = (system * BINS + bin) * HEADINGS + heading;
			double height = Math.min(HEIGHT * root[from + heading] * share, TOP[i]) - LEAST;
			if (height <= 0) continue;
			kx[count] = EAST[i];
			kz[count] = SOUTH[i];
			double now = EAST[i] * atX + SOUTH[i] * atZ - TURN[i] * seconds + START[i];
			phase[count] = now - Math.floor(now / (2 * Math.PI)) * 2 * Math.PI;
			a[count++] = height;
		}
		return count;
	}

	/** Height about the middle and slope along x and z at a camera relative place, each system by its share. */
	public void sum(double px, double pz, double[] share, double[] out) {
		Arrays.fill(out, 0, 3, 0);
		for (int system = 0, i = 0; system < SYSTEMS; system++) {
			for (; i < end[system]; i++) {
				double at = kx[i] * px + kz[i] * pz + phase[i], sin = Math.sin(at), cos = Math.cos(at);
				double height = a[i] * share[system], rise = height * (cos + 0.6 * sin * cos);
				out[0] += height * (sin - 0.15 * (1 - 2 * sin * sin));
				out[1] += kx[i] * rise;
				out[2] += kz[i] * rise;
			}
		}
	}
}
