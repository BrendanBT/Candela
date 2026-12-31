package dev.candela.weather.server;

import dev.candela.Candela;
import dev.candela.weather.FarAir;
import dev.candela.weather.Steering;
import dev.candela.weather.forecast.Forecast;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.Decree;
import dev.candela.weather.model.Ground;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Outlook;
import dev.candela.weather.model.Sources;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import org.jspecify.annotations.Nullable;

/**
 * Where it rains and thunders when Candela decides: cells of {@value #CELL} blocks round the player, worked out on a
 * worker every {@value #INTERVAL} ticks, and the same model asked directly outside them. Decides only while
 * something in the program can tell it the climate, which in singleplayer is the client; a server without that keeps
 * the game's own weather.
 */
public final class RainGrid implements Decree {
	public static final RainGrid INSTANCE = new RainGrid();
	public static final int CELLS = 64;
	public static final int CELL = 48;
	public static final int INTERVAL = 100;
	/** The game rains from the first and until under the second; thunder likewise. */
	private static final double RAIN_ON = 0.2, RAIN_OFF = 0.12, THUNDER_ON = 0.3, THUNDER_OFF = 0.2;
	private static final int AHEAD = 16 * 24000, AHEAD_STEP = 500;
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela rain grid");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	/** One keyframe of the cells, from the corner at {@code x}, {@code z}. */
	private record Keys(long time, int x, int z, float[] rain, float[] thunder) {
		boolean covers(double px, double pz) {
			double u = (px - x) / CELL - 0.5, v = (pz - z) / CELL - 0.5;
			return u >= 0 && v >= 0 && u < CELLS - 1 && v < CELLS - 1;
		}

		double at(float[] field, double px, double pz) {
			double u = (px - x) / CELL - 0.5, v = (pz - z) / CELL - 0.5;
			int column = (int) u, row = (int) v, at = row * CELLS + column;
			double fx = u - column, fz = v - row;
			return (field[at] * (1 - fx) + field[at + 1] * fx) * (1 - fz)
					+ (field[at + CELLS] * (1 - fx) + field[at + CELLS + 1] * fx) * fz;
		}
	}

	/** For the game tests only: /weather orders count, as their suites order the sky they judge. */
	public static volatile boolean testOrders;

	/** Set from the client thread of the same program, null where there is none or it is not its own world. */
	private volatile @Nullable Supplier<Ground> climate;
	private volatile @Nullable Keys from, to;
	private volatile long commandedUntil, lag;
	private volatile boolean commandRain, commandThunder;
	private volatile long now;
	private volatile boolean active;
	/** The lag is this world's, so {@link #clock} is right. */
	private volatile boolean known;
	private volatile boolean raining, thundering;
	private volatile long seed;
	private volatile BooleanSupplier expected = () -> false;
	private boolean begun;
	private boolean hurry;
	/** The weather has been decided since the last release. */
	private boolean ran;
	/** The next cells replace the old ones at once. */
	private boolean fresh;
	private boolean ruleSaid, orderSaid;
	private volatile int jumps;
	private volatile long lastSkip;
	private volatile int orders;
	/** The day time less the game time. */
	private volatile long dayOffset;
	private volatile @Nullable Steering wind;
	/** Guarded by this. */
	private @Nullable ColumnBuilder direct;
	/** Server thread only, as are the flags without volatile above. */
	private @Nullable CompletableFuture<Keys> pending;

	private RainGrid() {
	}

	public void tellClimate(@Nullable Supplier<Ground> source) {
		climate = source;
	}

	/** Whether this program's client will tell the climate of its own world. */
	public void expect(BooleanSupplier client) {
		expected = client;
	}

	/** Whether the simulation alone makes this server's weather. */
	public boolean simulates(MinecraftServer server) {
		return simulates(server.isDedicatedServer(), expected.getAsBoolean());
	}

	public static boolean simulates(boolean dedicated, boolean wanted) {
		return !dedicated && wanted;
	}

	public boolean active() {
		return active;
	}

	/** Whether {@link #clock} is right, also while the cells or the climate are still to come. */
	public boolean known() {
		return known;
	}

	/** The game time the newest cells are for, or -1. */
	public long keyTime() {
		Keys last = to;
		return last == null ? -1 : last.time;
	}

	/** The simulated wind of the decided world, or null. */
	public @Nullable Steering wind() {
		return active ? wind : null;
	}

	void stop() {
		active = known = false;
		from = to = null;
		pending = null;
		wind = null;
		synchronized (this) {
			direct = null;
		}
		climate = null;
		FarAir.world(null);
		raining = thundering = false;
		begun = false;
		commandedUntil = 0;
		ran = fresh = ruleSaid = orderSaid = false;
		lastSkip = 0;
	}

	void tick(MinecraftServer server) {
		ServerLevel level = server.overworld();
		if (server.isDedicatedServer() || !level.canHaveWeather()) {
			active = false;
			return;
		}
		WeatherHold hold = WeatherHold.of(level);
		if (!simulates(server)) {
			release(level, hold);
			return;
		}
		ran = true;
		if (!testOrders && hold.commandedUntil != 0) {
			hold.commandedUntil = 0;
			hold.setDirty();
			Candela.LOGGER.info("Candela: a saved /weather order was dropped");
		}
		if (!hold.simulated) {
			hold.simulated = true;
			hold.setDirty();
		}
		take(hold);
		now = level.getGameTime();
		dayOffset = level.getOverworldClockTime() - now;
		if (!ruleSaid && !level.getGameRules().get(GameRules.ADVANCE_WEATHER)) {
			Candela.LOGGER.info("Candela: gamerule advance_weather has no effect on the simulated weather");
			ruleSaid = true;
		}
		if (climate == null) {
			active = false;
			return;
		}
		FarAir.world(level);
		long stored = WeatherSeedData.of(level);
		if (wind == null || stored != seed) {
			seed = stored;
			wind = new Steering(seed);
			synchronized (this) {
				direct = null;
			}
			from = to = null;
		}
		if (!begun) {
			begun = true;
			raining = level.getWeatherData().isRaining();
			thundering = level.getWeatherData().isThundering();
		}
		if (server.getPlayerList().getPlayers().isEmpty()) return;
		ServerPlayer player = server.getPlayerList().getPlayers().get(0);
		FarAir.around(player.getX(), player.getZ(), now);
		// After a join or a teleport the last weather holds until the far air is there.
		if (FarAir.ready()) advance(level, player.getX(), player.getZ());
		// The first cells are built on the worker, rings and all: until they are here the saved rain holds.
		active = to != null;
		if (!active || fresh) return;
		double rain = rain(player.getX(), player.getZ()), thunder = thunder(player.getX(), player.getZ());
		step(rain, thunder);
	}

	private void step(double rain, double thunder) {
		raining = rain >= (raining ? RAIN_OFF : RAIN_ON);
		thundering = thunder >= (thundering ? THUNDER_OFF : THUNDER_ON);
	}

	/** Candela stopped deciding: the game's own weather goes on from the state it was left in. */
	private void release(ServerLevel level, WeatherHold hold) {
		known = false;
		if (ran) {
			active = ran = fresh = hurry = begun = raining = thundering = false;
			from = to = null;
			pending = null;
			wind = null;
			synchronized (this) {
				direct = null;
			}
			FarAir.world(null);
		}
		if (hold.simulated) {
			// At 0 the game draws a new length for the current state, and nothing flips.
			var data = level.getWeatherData();
			data.setClearWeatherTime(0);
			data.setRainTime(0);
			data.setThunderTime(0);
			hold.simulated = false;
			hold.setDirty();
		}
	}

	private void take(WeatherHold hold) {
		commandedUntil = hold.commandedUntil;
		commandRain = hold.rain;
		commandThunder = hold.thunder;
		lag = hold.lag;
		known = true;
	}

	/** Null while there is no climate or wind; either may go at any time, so each is read once. */
	private @Nullable Sources sources() {
		Supplier<Ground> told = climate;
		Steering steering = wind;
		return told == null || steering == null ? null : new Sources(seed, steering, told.get(), Outlook.UNKNOWN, null, true, this);
	}

	private void advance(ServerLevel level, double x, double z) {
		if (pending != null && pending.isDone()) {
			Keys built = pending.join();
			pending = null;
			from = to == null || fresh ? built : to;
			to = built;
			if (fresh) {
				fresh = false;
				jumps++;
			}
		}
		Keys last = to;
		// A jump in time or place leaves nothing worth blending from.
		if (last != null && (Math.abs(last.time - now) > 3 * INTERVAL || !last.covers(x, z))) from = to = last = null;
		if (pending != null || !hurry && last != null && now < last.time) return;
		Sources sources = sources();
		if (sources == null) return;
		hurry = false;
		long target = now + INTERVAL, dayTime = level.getOverworldClockTime() + INTERVAL;
		int cornerX = Math.floorDiv((int) Math.floor(x), CELL) * CELL - CELLS / 2 * CELL;
		int cornerZ = Math.floorDiv((int) Math.floor(z), CELL) * CELL - CELLS / 2 * CELL;
		pending = CompletableFuture.supplyAsync(() -> build(sources, target, dayTime, cornerX, cornerZ), WORKER);
	}

	private static Keys build(Sources sources, long time, long dayTime, int x, int z) {
		ColumnBuilder builder = new ColumnBuilder(sources);
		Column column = new Column();
		float[] rain = new float[CELLS * CELLS], thunder = new float[CELLS * CELLS];
		Moment moment = new Moment(time, dayTime, 0, 0);
		for (int cell = 0; cell < rain.length; cell++) {
			builder.fill(column, moment, x + (cell % CELLS + 0.5) * CELL, z + (cell / CELLS + 0.5) * CELL);
			rain[cell] = (float) column.fall;
			thunder[cell] = (float) column.thunder;
		}
		return new Keys(time, x, z, rain, thunder);
	}

	/** 0..1 at a place now. Safe from any thread while {@link #active}. */
	public double rain(double x, double z) {
		return value(x, z, false);
	}

	public double thunder(double x, double z) {
		return value(x, z, true);
	}

	private double value(double x, double z, boolean thunder) {
		Keys one = from, two = to;
		long time = now;
		if (one != null && two != null && one.covers(x, z) && two.covers(x, z)) {
			double part = two.time > one.time ? Math.clamp((time - one.time) / (double) (two.time - one.time), 0, 1) : 1;
			double a = one.at(thunder ? one.thunder : one.rain, x, z), b = two.at(thunder ? two.thunder : two.rain, x, z);
			return a + (b - a) * part;
		}
		Column found = direct(time, x, z);
		if (found == null) return 0;
		return thunder ? found.thunder : found.fall;
	}

	/** Outside the cells: the model at that place itself. */
	private synchronized @Nullable Column direct(long time, double x, double z) {
		if (direct == null) {
			Sources sources = sources();
			if (sources == null) return null;
			direct = new ColumnBuilder(sources);
		}
		Column column = new Column();
		direct.fill(column, new Moment(time, Math.floorMod(time + dayOffset, 24000L), 0, 0), x, z);
		return column;
	}

	/** Whether it is wet for play at a place: the game's own two thresholds, so the player's place matches its rain. */
	public boolean wet(Level level, double x, double z, boolean vanilla) {
		if (!active || level.dimension() != Level.OVERWORLD) return vanilla;
		return rain(x, z) >= (raining ? RAIN_OFF : RAIN_ON);
	}

	public boolean storming(Level level, double x, double z, boolean vanilla) {
		if (!active || level.dimension() != Level.OVERWORLD) return vanilla;
		return thunder(x, z) >= (thundering ? THUNDER_OFF : THUNDER_ON);
	}

	/** What the game's rain should be: the decision at the player, or null while /weather or the game rules. */
	public boolean @Nullable [] decision(ServerLevel level) {
		if (level.dimension() != Level.OVERWORLD || level.getGameTime() < commandedUntil) return null;
		if (active) return new boolean[] {raining, thundering};
		// The climate is still on its way: hold what was saved.
		if (!simulates(level.getServer())) return null;
		var saved = level.getWeatherData();
		return new boolean[] {saved.isRaining(), saved.isThundering()};
	}

	/** The model's rain at a place and game time: what the cells hold there when that time comes. */
	public double rainAt(long time, double x, double z) {
		Column found = direct(time, x, z);
		return found == null ? 0 : found.fall;
	}

	/** The next switches of the rain and thunder over the first player, as far as {@link #AHEAD} ticks. */
	Forecast forecast(ServerLevel level, int most) {
		if (level.getServer().getPlayerList().getPlayers().isEmpty()) return Forecast.UNKNOWN;
		ServerPlayer player = level.getServer().getPlayerList().getPlayers().get(0);
		List<Forecast.Step> steps = new ArrayList<>();
		boolean rain = level.getWeatherData().isRaining(), thunder = level.getWeatherData().isThundering();
		long from = level.getGameTime();
		for (long time = (from / AHEAD_STEP + 1) * AHEAD_STEP; steps.size() < most && time < from + AHEAD; time += AHEAD_STEP) {
			Column found = direct(time, player.getX(), player.getZ());
			if (found == null) return Forecast.UNKNOWN;
			boolean wet = found.fall >= (rain ? RAIN_OFF : RAIN_ON);
			boolean storm = found.thunder >= (thunder ? THUNDER_OFF : THUNDER_ON);
			if (wet != rain || storm != thunder) steps.add(new Forecast.Step(time, wet, storm));
			rain = wet;
			thunder = storm;
		}
		return new Forecast(true, List.copyOf(steps));
	}

	/** An order for {@code duration} ticks, kept for the game tests; see {@link #testOrders}. */
	public void command(MinecraftServer server, int duration, boolean rain, boolean thunder) {
		if (server.isDedicatedServer()) return;
		WeatherHold hold = WeatherHold.of(server.overworld());
		hold.commandedUntil = server.overworld().getGameTime() + duration;
		hold.rain = rain;
		hold.thunder = thunder;
		hold.setDirty();
		take(hold);
		// The old cells hold until the new ones are here, which are asked for at once.
		pending = null;
		hurry = true;
		orders++;
	}

	/** Counts orders and slept nights, so that the sky too is built again at once. */
	public int orders() {
		return orders;
	}

	/** A night was slept through: the weather's clock goes on by the ticks the day clock skipped. */
	public void slept(MinecraftServer server, long skipped) {
		if (skipped <= 0 || !simulates(server)) return;
		ServerLevel level = server.overworld();
		long game = level.getGameTime();
		WeatherHold hold = WeatherHold.of(level);
		if (active && !server.getPlayerList().getPlayers().isEmpty()) {
			// What rains on waking follows from the night's course, as the forecast follows it.
			ServerPlayer player = server.getPlayerList().getPlayers().get(0);
			for (long time = (game / AHEAD_STEP + 1) * AHEAD_STEP; time < game + skipped; time += AHEAD_STEP) {
				Column found = direct(time, player.getX(), player.getZ());
				if (found != null) step(found.fall, found.thunder);
			}
			Column found = direct(game + skipped, player.getX(), player.getZ());
			if (found != null) step(found.fall, found.thunder);
		}
		hold.lag -= skipped;
		hold.setDirty();
		lag = hold.lag;
		dayOffset += skipped;
		synchronized (this) {
			direct = null;
		}
		pending = null;
		hurry = fresh = true;
		orders++;
		lastSkip = skipped;
	}

	/** Counts the builds that replaced the cells at once. */
	public int jumps() {
		return jumps;
	}

	/** The ticks of the last slept night. */
	public long lastSkip() {
		return lastSkip;
	}

	public long commandedUntil() {
		return commandedUntil;
	}

	/** A weather order was turned away; logged once a world. */
	public void refused() {
		if (orderSaid) return;
		orderSaid = true;
		Candela.LOGGER.info("Candela: a weather order was ignored; the simulation decides");
	}

	@Override
	public long clock(long time) {
		return time - lag;
	}

	@Override
	public double rain(long time, double computed) {
		if (time < commandedUntil) return commandRain ? Math.max(computed, 0.6) : 0;
		return computed;
	}

	@Override
	public double thunder(long time, double computed) {
		if (time < commandedUntil) return commandThunder ? Math.max(computed, 0.8) : 0;
		return computed;
	}
}
