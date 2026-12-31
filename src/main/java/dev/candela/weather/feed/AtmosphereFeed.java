package dev.candela.weather.feed;

import dev.candela.weather.WeatherCosts;
import dev.candela.Settings;
import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.Steering;
import dev.candela.weather.SkyWind;
import dev.candela.weather.forecast.ClientForecast;
import dev.candela.weather.model.Decree;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Sources;
import dev.candela.weather.server.RainGrid;
import dev.candela.weather.span.AtmosphereSystem;
import dev.candela.weather.span.ClassicSource;
import dev.candela.weather.span.SimulatedSource;
import dev.candela.weather.span.SpanBuilder;
import dev.candela.weather.span.SpanMap;
import dev.candela.weather.span.WeatherSource;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/**
 * Runs the simulation from the client's world at every weather level; in Ultra light it holds and starts nothing.
 * {@link #tick} belongs on the client tick, after {@link LocalWeather#tick}.
 */
public final class AtmosphereFeed {
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela atmosphere");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	private static @Nullable AtmosphereSystem system;
	private static @Nullable ClientLevel world;
	private static ForestTiles woods = new ForestTiles();
	private static SwitchLog switches = new SwitchLog();
	private static long seed;
	private static boolean decided;
	private static int orders;
	/** The running system's own. Taken on the client thread: making a snapshot writes to the tiles. */
	private static @Nullable AtomicReference<ClimateSnapshot> climate;

	private AtmosphereFeed() {
	}

	/** Whether there is simulated weather. In Ultra light everything is the game's. */
	public static boolean wanted() {
		return Settings.simulated();
	}

	public static void tick(@Nullable ClientLevel level, @Nullable Player player) {
		SkyWind wind = LocalWeather.wind();
		// Until the simulated wind is ready the built in weather stays.
		if (level == null || player == null || !(wind instanceof Steering) || !wanted()) {
			release();
			return;
		}
		// While the climate or the first cells are on their way, the last sky of the same level stays.
		if (!LocalWeather.climateReady() || DecidedFeed.deciding(level) && !RainGrid.INSTANCE.active()) {
			if (world != level) system = null;
			return;
		}
		boolean decides = DecidedFeed.deciding(level) && RainGrid.INSTANCE.active();
		if (system == null || world != level || seed != LocalWeather.seed() || decides != decided) {
			decided = decides;
			climate = new AtomicReference<>(LocalWeather.climate());
			world = level;
			seed = LocalWeather.seed();
			woods = new ForestTiles();
			switches = new SwitchLog();
			system = start(seed, wind);
		}
		long now = level.getGameTime();
		float rain = level.getRainLevel(1), thunder = level.getThunderLevel(1);
		climate.set(LocalWeather.climate());
		long start = System.nanoTime();
		woods.probe(level, player.getX(), player.getZ());
		WeatherCosts.add(WeatherCosts.Part.CLIMATE, System.nanoTime() - start);
		switches.update(now, ClientForecast.forecast(level), rain, thunder);
		if (orders != RainGrid.INSTANCE.orders()) {
			orders = RainGrid.INSTANCE.orders();
			system.hurry();
		}
		system.tick(new Moment(now, level.getOverworldClockTime(), rain, thunder), player.getX(), player.getZ());
	}

	/** Lets the system and all it read go; a build under way ends on its own. */
	private static void release() {
		if (system == null && world == null) return;
		system = null;
		world = null;
		climate = null;
		woods = new ForestTiles();
		switches = new SwitchLog();
	}

	/** Where readers ask about the sky, or null while the built in weather is all there is. */
	public static @Nullable WeatherSource source() {
		return system == null ? null : system.source();
	}

	/** The simulated keyframes to draw, or null while the built in weather is all there is. */
	public static SimulatedSource.@Nullable Keys keys() {
		return system != null && system.source() instanceof SimulatedSource simulated ? simulated.keys() : null;
	}

	public static double buildMilliseconds() {
		return system == null ? 0 : system.buildMilliseconds();
	}

	private static AtmosphereSystem start(long seed, SkyWind wind) {
		Sources sources = new Sources(seed, wind, new ClimateGround(climate::get, woods), new LiveOutlook(switches), null, decided,
				decided ? RainGrid.INSTANCE : Decree.NONE);
		AtmosphereSystem started = new AtmosphereSystem(WORKER, () -> new SpanBuilder(sources, SpanMap.SIDE),
			new ClassicSource(LocalWeather::from, LocalWeather::to));
		started.setSimulated(true);
		return started;
	}
}
