package dev.candela.weather;

import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.weather.feed.AtmosphereFeed;
import java.lang.ref.WeakReference;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/** The one door to the local weather. Main thread only; {@link WeatherMap}s may be handed to any thread. */
public final class LocalWeather {
	/** A keyframe is started this long before it is needed. */
	private static final int LEAD = 20;
	private static final int SEED_TICKS = 20;
	private static final boolean DEBUG = Boolean.getBoolean("candela.weather.debug");

	private static final WeatherWorker worker = new WeatherWorker();
	private static ClimateProbe probe = new ClimateProbe();
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static @Nullable WindModel wind;
	/** The simulated weather's wind, handed out once a worker has run it up to the world's age. */
	private static @Nullable Steering steering;
	private static @Nullable CompletableFuture<Void> running;
	private static long seed;
	private static @Nullable WeatherMap from, to, ahead;
	private static int ticks;

	private LocalWeather() {
	}

	public static void tick(@Nullable ClientLevel level, @Nullable Player player) {
		if (!Settings.simulated() || level == null || player == null
				|| level.dimensionType().skybox() != DimensionType.Skybox.OVERWORLD || level.dimensionType().hasCeiling()) {
			if (wind != null) clear();
			return;
		}
		if (!world.refersTo(level)) {
			clear();
			world = new WeakReference<>(level);
		}
		if (wind == null || ++ticks % SEED_TICKS == 0) {
			long current = WeatherSeed.of(level);
			if (wind == null || current != seed) {
				seed = current;
				wind = new WindModel(seed);
				Steering made = new Steering(seed);
				steering = made;
				long age = level.getGameTime();
				running = CompletableFuture.runAsync(() -> made.prepare(age + 24000));
				worker.drop();
				from = to = ahead = null;
			}
		}
		WeatherCosts.tick();
		long start = System.nanoTime();
		probe.tick(level, player.getX(), player.getZ());
		WeatherCosts.add(WeatherCosts.Part.CLIMATE, System.nanoTime() - start);
		advance(level, player, level.getGameTime());
		if (from != null) WeatherTexture.update(from, to);
		if (DEBUG && from != null && ticks % WeatherMap.INTERVAL == 0) log(level.getGameTime(), player);
	}

	/** Forgets the level and frees the textures. */
	public static void clear() {
		worker.drop();
		probe = new ClimateProbe();
		world = new WeakReference<>(null);
		wind = null;
		steering = null;
		running = null;
		seed = 0;
		ticks = 0;
		from = to = ahead = null;
		WeatherTexture.clear();
		WeatherCosts.rest();
	}

	/** The keyframe being left, or null before the first build. */
	public static @Nullable WeatherMap from() {
		return from;
	}

	/** The keyframe being approached. Blend with {@link WeatherMap#blend}. */
	public static @Nullable WeatherMap to() {
		return to;
	}

	/** The land as probed so far, for the local wind. */
	public static ClimateSnapshot climate() {
		return probe.snapshot();
	}

	/** False while the land's climate is still being asked of the generator. */
	public static boolean climateReady() {
		return probe.ready();
	}

	/** The wind that carries the weather at the current quality. */
	public static @Nullable SkyWind wind() {
		Steering simulated = steering();
		return simulated != null && AtmosphereFeed.wanted() ? simulated : wind;
	}

	/** The simulated wind at any quality, or null while it is still being run up. */
	public static @Nullable Steering steering() {
		return running != null && running.isDone() ? steering : null;
	}

	public static long seed() {
		return seed;
	}

	/** One channel of {@link WeatherMap} here and now, or 0 before the first build. */
	public static float sample(int channel, double x, double z, double gameTime) {
		return from == null ? 0 : WeatherMap.blend(from, to, gameTime, channel, x, z);
	}

	/** How long the last keyframe took on the worker. */
	public static long lastBuildNanos() {
		return worker.lastNanos();
	}

	private static void advance(ClientLevel level, Player player, long now) {
		// Game time moved further than blending can follow, so what is held is no use.
		boolean jumped = from != null && (now < from.time() - WeatherMap.INTERVAL * 2 || now > to.time() + WeatherMap.INTERVAL);
		if (jumped) from = to = ahead = null;
		WeatherMap built = worker.poll();
		if (built != null) {
			if (from == null) {
				if (Math.abs(built.time() - now) <= WeatherMap.INTERVAL * 2) from = to = built;
			} else if (built.time() > to.time()) {
				ahead = built;
			}
		}
		if (ahead != null && now >= to.time()) {
			from = to;
			to = ahead;
			ahead = null;
		}
		long target;
		if (from == null) {
			target = (Math.floorDiv(now, WeatherMap.INTERVAL) + 1) * WeatherMap.INTERVAL;
		} else if (ahead == null && now >= to.time() - LEAD) {
			target = to.time() + WeatherMap.INTERVAL;
		} else {
			return;
		}
		if (!worker.idle()) return;
		worker.request(seed, wind, probe.snapshot(), target, level.getOverworldClockTime(), level.getRainLevel(1), level.getThunderLevel(1),
			WeatherMap.originFor(player.getX()), WeatherMap.originFor(player.getZ()));
	}

	private static void log(long now, Player player) {
		double x = player.getX(), z = player.getZ();
		Candela.LOGGER.info("Weather: low {} mid {} high {} rain {} type {} density {}, build {} ms",
			sample(WeatherMap.LOW, x, z, now), sample(WeatherMap.MID, x, z, now), sample(WeatherMap.HIGH, x, z, now),
			sample(WeatherMap.PRECIPITATION, x, z, now), sample(WeatherMap.TYPE, x, z, now), sample(WeatherMap.DENSITY, x, z, now),
			worker.lastNanos() / 1.0e6);
	}
}
