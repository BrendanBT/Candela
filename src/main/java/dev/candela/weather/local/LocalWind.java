package dev.candela.weather.local;

import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.Steering;
import dev.candela.weather.WeatherCosts;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.model.GroundWind;
import dev.candela.weather.wind.FixedWind;
import java.lang.ref.WeakReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The one owner of the local wind: everything that moves asks here, or reads the texture made from here. Visual only.
 * Surveys on the client thread, solves on a background worker every ten ticks and blends from one answer to the next.
 * All methods but {@link #broad} are for the client thread.
 */
public final class LocalWind {
	private static final int INTERVAL = 10;

	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static ColumnSurvey survey = new ColumnSurvey();
	/** Null below High quality, where every solve looks at everything. */
	private static @Nullable WindKept kept;
	private static @Nullable WindField from, to, shown;
	/** The ground wind and gustiness each of those fields was solved for. */
	private static @Nullable Ground fromGround, toGround, shownGround;
	/** Only a solve uses it, and there is one at a time. */
	private static @Nullable GroundWind flow;
	private static volatile @Nullable Solved done;
	private static boolean busy;
	private static int age, generation, version;
	private static long solveNanos, surveyNanos;
	/** The global values {@link #at} and its companions read, taken by {@link #hold}. */
	private static WindQuery.@Nullable Frame held;

	/** Blocks a second east and south over open level ground, and 0..1. */
	private record Ground(double x, double z, double gustiness) {
		static Ground blend(Ground a, Ground b, double t) {
			return new Ground(a.x + (b.x - a.x) * t, a.z + (b.z - a.z) * t, a.gustiness + (b.gustiness - a.gustiness) * t);
		}
	}

	private record Solved(int generation, @Nullable WindField field, @Nullable Ground ground, long nanos) {
	}

	private LocalWind() {
	}

	public static void tick(@Nullable ClientLevel level, @Nullable Vec3 eye) {
		if (!Settings.simulated() || level == null || eye == null) {
			// A solve that ends after the clear is dropped here.
			if (world.get() != null) clear();
			else collect();
			return;
		}
		if (!world.refersTo(level)) {
			clear();
			world = new WeakReference<>(level);
		}
		int cellX = (int) Math.floor(eye.x / 2), cellZ = (int) Math.floor(eye.z / 2);
		long start = System.nanoTime();
		survey.tick(level, cellX, cellZ);
		surveyNanos = System.nanoTime() - start;
		WeatherCosts.add(WeatherCosts.Part.SURVEY, surveyNanos);
		collect();
		SkyWind model = LocalWeather.wind();
		if (model == null) {
			from = to = shown = null;
			fromGround = toGround = shownGround = null;
			return;
		}
		if (to != null && age < INTERVAL) {
			age++;
			shown = WindField.blend(from, to, age / (float) INTERVAL);
			shownGround = Ground.blend(fromGround, toGround, age / (double) INTERVAL);
			version++;
		}
		if (!busy && (to == null || age >= INTERVAL)) request(level, model, eye, cellX, cellZ);
	}

	private static void clear() {
		world = new WeakReference<>(null);
		survey = new ColumnSurvey();
		kept = null;
		from = to = shown = null;
		fromGround = toGround = shownGround = null;
		held = null;
		generation++;
		version++;
	}

	private static void collect() {
		Solved solved = done;
		if (solved == null) return;
		done = null;
		busy = false;
		if (solved.generation != generation || solved.field == null) return;
		solveNanos = solved.nanos;
		from = shown == null ? solved.field : shown;
		to = solved.field;
		fromGround = shown == null ? solved.ground : shownGround;
		toGround = solved.ground;
		if (shown == null) {
			shown = to;
			shownGround = toGround;
			version++;
		}
		age = 0;
	}

	private static void request(ClientLevel level, SkyWind model, Vec3 eye, int cellX, int cellZ) {
		ClimateSnapshot climate = LocalWeather.climate();
		ColumnStore columns = survey.store.copy();
		long now = (long) WindFrame.clock(level, 0);
		// The first field is always solved for the calm wind, so the known one comes in by a blend.
		boolean real = shown != null && DecidedFeed.told(level);
		FixedWind.Velocity fixed = FixedWind.get();
		boolean mountains = AtmosphereFeed.wanted();
		if (!mountains) kept = null;
		else if (kept == null) kept = new WindKept();
		WindKept seen = kept;
		double gustiness = model.gustiness(WindLayer.LOW, now, WindFrame.storm(level));
		double dayTicks = level.getOverworldClockTime() % 24000, clear = 1 - level.getRainLevel(1);
		int originX = cellX - WindField.SIDE / 2, originZ = cellZ - WindField.SIDE / 2;
		int job = generation;
		busy = true;
		Util.backgroundExecutor().execute(() -> {
			WindField field = null;
			Ground ground = null;
			long start = System.nanoTime();
			try {
				ground = ground(model, fixed, real, now, eye.x, eye.z, gustiness);
				WindSolver.Global global = new WindSolver.Global(ground.x, ground.z, gustiness, dayTicks, mountains, clear);
				field = WindSolver.solve(columns, new ClimateLandform(climate), global, originX, originZ, seen);
			} catch (RuntimeException e) {
				Candela.LOGGER.warn("Local wind failed", e);
			} finally {
				done = new Solved(job, field, ground, System.nanoTime() - start);
			}
		});
	}

	/** On the worker: a new {@link GroundWind} is slow to answer first. */
	private static Ground ground(SkyWind model, FixedWind.@Nullable Velocity fixed, boolean real, long now, double x, double z,
			double gustiness) {
		if (fixed != null) return new Ground(fixed.x(), fixed.z(), gustiness);
		double[] wind = new double[2];
		if (real && model instanceof Steering steering) {
			if (flow == null || !flow.of(steering)) flow = new GroundWind(steering);
			flow.at(now, x, z, wind);
		} else {
			GroundWind.calm(model, now, wind);
		}
		return new Ground(wind[0], wind[1], gustiness);
	}

	/** The ground wind the shown field belongs to, before the land changes it, in blocks a second; 0 without one. */
	public static double groundX() {
		return shownGround == null ? 0 : shownGround.x;
	}

	public static double groundZ() {
		return shownGround == null ? 0 : shownGround.z;
	}

	/** 0..1, of the same moment. */
	static double gustiness() {
		return shownGround == null ? 0 : shownGround.gustiness;
	}

	/**
	 * What the large landforms make of a ground wind at a place, into {@code out}; {@code clear} is 0..1 the open sky.
	 * Any thread.
	 */
	public static void broad(ClimateSnapshot climate, double x, double z, double gx, double gz, double dayTicks, double clear,
			double[] out) {
		LargeWind.at(new ClimateLandform(climate), x, z, gx, gz, dayTicks, true, clear, out);
	}

	/** The wind at a point, gust included: what the shaders see there. Calm before the first answer. */
	public static Wind sample(double x, double y, double z) {
		WindQuery.Frame frame = WindFrame.current();
		return shown == null || frame == null ? Wind.CALM : WindQuery.at(shown, frame, x, y, z);
	}

	/** Takes the global wind of this moment for many reads by {@link #at}; false when there is nothing to read. */
	public static boolean hold() {
		held = WindFrame.current();
		return shown != null && held != null;
	}

	/** {@link WindQuery#into} with the held values. Only after a true {@link #hold}. */
	public static void at(double x, double y, double z, double[] o) {
		WindQuery.into(shown, held, x, y, z, o);
	}

	/** The held global wind in blocks per second. */
	public static double globalX() {
		return held.windX();
	}

	public static double globalZ() {
		return held.windZ();
	}

	/**
	 * What land and sea make of the shown ground wind at a place, before walls and woods, into {@code out}: blocks a second
	 * east and south. Only after a true {@link #hold}.
	 */
	public static void above(ClientLevel level, double x, double z, double[] out) {
		LargeWind.at(new ClimateLandform(LocalWeather.climate()), x, z, groundX(), groundZ(), level.getOverworldClockTime() % 24000,
			AtmosphereFeed.wanted(), 1 - level.getRainLevel(1), out);
	}

	/** Whether there is a local wind here. */
	public static boolean active() {
		return shown != null;
	}

	/** Top of the 2-block cell that holds the block column, leaves not counted, or NaN. */
	public static float columnTop(int blockX, int blockZ) {
		return survey.store.solid(blockX >> 1, blockZ >> 1);
	}

	/** Open water around a block column: near 0 on a pond, 1 on the sea and where nothing is known. */
	public static double openWater(int blockX, int blockZ) {
		return new Terrain(survey.store).fetch(blockX >> 1, blockZ >> 1);
	}

	static @Nullable WindField field() {
		return shown;
	}

	static int version() {
		return version;
	}

	/** How long the last solve took on the worker, and the last survey on the client thread. */
	public static long solveNanos() {
		return solveNanos;
	}

	public static long surveyNanos() {
		return surveyNanos;
	}
}
