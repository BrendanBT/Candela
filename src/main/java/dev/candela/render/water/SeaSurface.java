package dev.candela.render.water;

import dev.candela.render.WaveWind;
import dev.candela.weather.model.Sea;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * The simulated sea as it is drawn round the camera: follows {@link SeaState} softly, keeps the waves' clock and lists
 * the waves once a frame for include/surf.glsl. Client thread only.
 */
public final class SeaSurface {
	/** For tests: a sea of 3 blocks with the longest list of waves, for its cost. */
	private static final String FULL_PROPERTY = "candela.seaFull";
	/** Seconds in which the sea follows the simulation. */
	private static final double EASE = 3;
	private static final float[] CALM = new float[Sea.VALUES];

	static final SeaWaves WAVES = new SeaWaves();
	/** Roots of the energies of the wind's sea, then of the swell; the bin of each one's length. */
	private static final double[] ROOT = new double[2 * Sea.HEADINGS], BIN = new double[2];
	private static final double[] SHARE = new double[SeaWaves.SYSTEMS], SUM = new double[3];
	private static final float[] SHORE = new float[3];
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static long last;
	private static double seconds, eyeX, eyeY, eyeZ, windHeight, swellHeight;

	/** For tests: nanoseconds of the last {@link #frame}. */
	public static long spent;

	private SeaSurface() {
	}

	/** Once a frame, before the {@code Surf} block is written. */
	static void frame(ClientLevel level, Vec3 eye) {
		long start = System.nanoTime();
		double step = Math.min((start - last) * 1.0e-9, 0.1);
		last = start;
		boolean fresh = !world.refersTo(level);
		if (fresh) {
			world = new WeakReference<>(level);
			Arrays.fill(ROOT, 0);
		}
		eyeX = eye.x;
		eyeY = eye.y;
		eyeZ = eye.z;
		tell(level, step, fresh);
		if (System.getProperty(FULL_PROPERTY) != null) {
			Arrays.fill(ROOT, 0.75);
			BIN[0] = 4.69;
			BIN[1] = 5.82;
		} else {
			float[] node = SeaState.ready() ? SeaState.node(eyeX, eyeZ) : CALM;
			double share = Boolean.getBoolean(WaveWind.SNAP_PROPERTY) ? 1 : 1 - Math.exp(-step / EASE);
			double period = node[Sea.PERIOD];
			follow(0, node, 39 * height(node, 0), share);
			follow(1, node, 1.56 * period * period, share);
		}
		windHeight = height(0);
		swellHeight = height(1);
		WAVES.begin(eyeX, eyeZ, seconds);
		for (int system = 0; system < 2; system++) WAVES.add(system, ROOT, system * Sea.HEADINGS, BIN[system]);
		spent = System.nanoTime() - start;
	}

	/** The weather's clock in seconds, smooth between its steps. */
	private static void tell(ClientLevel level, double step, boolean fresh) {
		String stopped = System.getProperty(WaveWind.CLOCK_PROPERTY);
		if (stopped != null) {
			seconds = Double.parseDouble(stopped);
			return;
		}
		double partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		double target = (SeaState.clock(level) + partial) / 20;
		seconds += step;
		seconds += (target - seconds) * Math.min(1, 2 * step);
		if (fresh || Math.abs(target - seconds) > 1) seconds = target;
	}

	/** Eases roots, not energies: heights then change evenly. The length jumps only where nothing of it shows. */
	private static void follow(int system, float[] node, double length, double share) {
		int from = system * Sea.HEADINGS;
		if (height(node, from) >= 0.001) {
			BIN[system] += (SeaWaves.bin(length) - BIN[system]) * (height(system) < 0.02 ? 1 : share);
		}
		for (int i = from; i < from + Sea.HEADINGS; i++) ROOT[i] += (Math.sqrt(Math.max(node[i], 0)) - ROOT[i]) * share;
	}

	private static double height(float[] node, int from) {
		double energy = 0;
		for (int i = from; i < from + Sea.HEADINGS; i++) energy += Math.max(node[i], 0);
		return Math.sqrt(energy);
	}

	private static double height(int system) {
		double energy = 0;
		for (int i = system * Sea.HEADINGS; i < (system + 1) * Sea.HEADINGS; i++) energy += ROOT[i] * ROOT[i];
		return Math.sqrt(energy);
	}

	/** Whole height in blocks of the wind's sea at the camera, eased. */
	static double windHeight() {
		return windHeight;
	}

	static double swellHeight() {
		return swellHeight;
	}

	/** No crest stands higher above the flat water. */
	static double crest() {
		double sum = 0;
		for (int i = 0; i < WAVES.end[SeaWaves.SYSTEMS - 1]; i++) sum += WAVES.a[i];
		return 1.15 * sum + 0.5 * Math.hypot(windHeight, swellHeight);
	}

	/** The waves' clock in seconds. */
	public static double now() {
		return seconds;
	}

	/** Blocks the open sea stands above the flat water at a place in the world, without the limit near the eye. */
	public static double height(double x, double z) {
		return ShoreField.sample(x, z, SHORE) ? sea() * rise(x - eyeX, z - eyeZ) : 0;
	}

	/** As {@link #height(double, double)}, as the raised surface draws it; the surf at the shore is not in it. */
	public static double drawn(double x, double z) {
		if (!ShoreField.sample(x, z, SHORE)) return 0;
		double px = x - eyeX, pz = z - eyeZ;
		double high = soft(rise(px, pz), limit(eyeY - SHORE[0], px, pz, WaveFrame.boats));
		return sea() * high * (1 - smoothstep(52, 62, Math.max(Math.abs(px), Math.abs(pz))));
	}

	/** Share of the open sea at the place last sampled. */
	private static double sea() {
		return SHORE[2] <= 0.001 ? 0 : SHORE[1] * smoothstep(0.02, 0.25, SHORE[2]);
	}

	/** The open sea at a camera relative place, never below the flat water. */
	private static double rise(double px, double pz) {
		share(SHARE);
		WAVES.sum(px, pz, SHARE, SUM);
		double wind = windHeight * SHARE[0], swell = swellHeight * SHARE[1];
		return Math.max(0, 0.5 * Math.sqrt(wind * wind + swell * swell + SHARE[2] * SHARE[2]) + SUM[0]);
	}

	/** As sea_share of surf.glsl. */
	private static void share(double[] out) {
		out[0] = out[1] = 1;
		out[2] = 0;
	}

	/** How high the water may stand at a camera relative place, for an eye {@code up} over it and boats, as sea_near. */
	static double limit(double up, double px, double pz, float[] boats) {
		double limit = Math.max(0, up - 0.15) + 0.5 * Math.max(0, Math.hypot(px, pz) - 2);
		for (int i = 0; i < boats.length; i += 2) {
			limit = Math.min(limit, 0.15 + 0.5 * Math.max(0, Math.hypot(px - boats[i], pz - boats[i + 1]) - 1.5));
		}
		return limit;
	}

	/** A height bent under its limit: untouched up to 0.7 of it. */
	static double soft(double height, double limit) {
		if (limit <= 0) return 0;
		double x = height / limit;
		return x <= 0.7 ? height : limit * (1 - 0.3 * Math.exp((0.7 - x) / 0.3));
	}

	static double smoothstep(double low, double high, double value) {
		double t = Math.clamp((value - low) / (high - low), 0.0, 1.0);
		return t * t * (3 - 2 * t);
	}
}
