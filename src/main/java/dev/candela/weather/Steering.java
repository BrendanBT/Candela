package dev.candela.weather;

import dev.candela.weather.model.Ring;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The simulated weather's wind, from the ring of band 0: its mean sets the strength, its
 * first wave the turn, so it is the same for everyone in the world. Offsets are its exact integral. Also holds the
 * rings of all bands. Safe to ask from any thread.
 */
public final class Steering implements SkyWind {
	private static final double TURN = Math.toRadians(40);
	private static final double SECONDS = Ring.STEP / 20.0;
	private static final ExecutorService WARMER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela weather rings");
		thread.setDaemon(true);
		return thread;
	});

	private final long seed;
	private final WindModel gusts;
	/** The seed's prevailing direction and speed. */
	public final double alongX;
	public final double alongZ;
	private final double base;
	private final Map<Integer, Ring> rings = new ConcurrentHashMap<>();
	private final double[] state = new double[Ring.PLACES];
	/** Velocity and offset at every step so far, x and z of each. */
	private double[] steps = new double[4 * 1024];
	private int count;
	/** The same at the steps before tick 0, by how many before; made when first asked for. */
	private double[] past;
	private final SkyWind withPast = new Past();
	private final double nudge;
	private final Set<Integer> warmed = ConcurrentHashMap.newKeySet();

	public Steering(long seed) {
		this(seed, 0);
	}

	public Steering(long seed, double nudge) {
		this.seed = seed;
		this.nudge = nudge;
		gusts = new WindModel(seed);
		double angle = (WeatherNoise.hash(seed, 0, 0x57494E44) >>> 11) * 0x1.0p-53 * Math.PI * 2;
		alongX = StrictMath.cos(angle);
		alongZ = StrictMath.sin(angle);
		base = 3 + 3 * ((WeatherNoise.hash(seed, 1, 0x57494E44) >>> 11) * 0x1.0p-53);
	}

	public long seed() {
		return seed;
	}

	public Ring ring(int band) {
		return rings.computeIfAbsent(band, b -> new Ring(seed, b, nudge));
	}

	/** Makes a band's ring and steps it up to a tick, off the threads of the game. */
	public void warm(int band, long ticks) {
		if (warmed.add(band)) WARMER.execute(() -> ring(band).state(ticks, new double[Ring.PLACES]));
	}

	/** Steps the wind up to a tick: run on a worker for an old world before the wind is asked. */
	public synchronized void prepare(long ticks) {
		int wanted = (int) (Math.max(0, ticks) / Ring.STEP) + 2;
		Ring ring = ring(0);
		while (count < wanted) {
			if (4 * (count + 1) > steps.length) steps = Arrays.copyOf(steps, steps.length * 2);
			ring.state((double) count * Ring.STEP, state);
			int at = 4 * count;
			velocity(state, (double) count * Ring.STEP, steps, at);
			if (count > 0) {
				steps[at + 2] = steps[at - 2] + SECONDS * 0.5 * (steps[at - 4] + steps[at]);
				steps[at + 3] = steps[at - 1] + SECONDS * 0.5 * (steps[at - 3] + steps[at + 1]);
			}
			count++;
		}
	}

	/** The wind of a state of the ring at a tick: x and z into {@code into} from {@code at}. */
	private void velocity(double[] state, double ticks, double[] into, int at) {
		double mean = 0, wave = 0;
		for (int i = 0; i < Ring.PLACES; i++) {
			mean += state[i] / Ring.PLACES;
			wave += state[i] * StrictMath.sin(Math.PI * 2 * i / Ring.PLACES) * 2 / Ring.PLACES;
		}
		double winter = (Ring.forcing(ticks) - 8) / 2;
		double strength = Math.clamp(0.9 + 0.25 * (mean - 2.3) + 0.3 * winter, 0.6, 1.8);
		double turn = TURN * Math.clamp(wave / 2, -1, 1);
		double cos = StrictMath.cos(turn), sin = StrictMath.sin(turn);
		into[at] = base * strength * (alongX * cos - alongZ * sin);
		into[at + 1] = base * strength * (alongX * sin + alongZ * cos);
	}

	/** Velocity ({@code part} 0, 1) or offset (2, 3) of the middle of the air: linear and its integral between steps. */
	private synchronized double at(int part, double ticks) {
		double t = Math.max(0, ticks) / Ring.STEP;
		int step = (int) t;
		prepare((long) ticks);
		double f = t - step;
		int at = 4 * step + (part & 1);
		double from = steps[at], to = steps[at + 4];
		if (part < 2) return from + (to - from) * f;
		return steps[at + 2] + SECONDS * f * (from + 0.5 * (to - from) * f);
	}

	/** As {@link #at}, but before tick 0 from the ring's history instead of standing still. */
	private synchronized double before(int part, double ticks) {
		if (ticks >= 0) return at(part, ticks);
		if (past == null) past = history();
		double t = Math.max(-Ring.HISTORY, ticks / Ring.STEP);
		int step = (int) Math.floor(t);
		double f = t - step;
		int at = -4 * step + (part & 1);
		double from = past[at], to = past[at - 4];
		if (part < 2) return from + (to - from) * f;
		return past[-4 * step + part] + SECONDS * f * (from + 0.5 * (to - from) * f);
	}

	private double[] history() {
		prepare(0);
		double[] made = new double[4 * (Ring.HISTORY + 1)], old = new double[Ring.PLACES];
		System.arraycopy(steps, 0, made, 0, 4);
		Ring ring = ring(0);
		for (int m = 1; m <= Ring.HISTORY; m++) {
			double ticks = -(double) m * Ring.STEP;
			int at = 4 * m;
			ring.history(ticks, old);
			velocity(old, ticks, made, at);
			made[at + 2] = made[at - 2] - SECONDS * 0.5 * (made[at - 4] + made[at]);
			made[at + 3] = made[at - 1] - SECONDS * 0.5 * (made[at - 3] + made[at + 1]);
		}
		return made;
	}

	/** This wind with a history before tick 0, where it otherwise stands still: for the sea's look-back alone. */
	public SkyWind withPast() {
		return withPast;
	}

	@Override
	public double velocityX(WindLayer layer, double ticks) {
		return (at(0, ticks) * layer.cos - at(1, ticks) * layer.sin) * layer.scale;
	}

	@Override
	public double velocityZ(WindLayer layer, double ticks) {
		return (at(0, ticks) * layer.sin + at(1, ticks) * layer.cos) * layer.scale;
	}

	@Override
	public double offsetX(WindLayer layer, double ticks) {
		return (at(2, ticks) * layer.cos - at(3, ticks) * layer.sin) * layer.scale;
	}

	@Override
	public double offsetZ(WindLayer layer, double ticks) {
		return (at(2, ticks) * layer.sin + at(3, ticks) * layer.cos) * layer.scale;
	}

	@Override
	public double gustiness(WindLayer layer, double ticks, double storm) {
		return gusts.gustiness(layer, ticks, storm);
	}

	/** {@link #withPast}. */
	private final class Past implements SkyWind {
		@Override
		public double velocityX(WindLayer layer, double ticks) {
			return (before(0, ticks) * layer.cos - before(1, ticks) * layer.sin) * layer.scale;
		}

		@Override
		public double velocityZ(WindLayer layer, double ticks) {
			return (before(0, ticks) * layer.sin + before(1, ticks) * layer.cos) * layer.scale;
		}

		@Override
		public double offsetX(WindLayer layer, double ticks) {
			return (before(2, ticks) * layer.cos - before(3, ticks) * layer.sin) * layer.scale;
		}

		@Override
		public double offsetZ(WindLayer layer, double ticks) {
			return (before(2, ticks) * layer.sin + before(3, ticks) * layer.cos) * layer.scale;
		}

		@Override
		public double gustiness(WindLayer layer, double ticks, double storm) {
			return Steering.this.gustiness(layer, ticks, storm);
		}
	}
}
