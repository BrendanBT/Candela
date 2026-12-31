package dev.candela.render.water;

import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.render.WaveWind;
import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.FarAir;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.Steering;
import dev.candela.weather.WeatherCosts;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.model.Fetch;
import dev.candela.weather.model.Large;
import dev.candela.weather.model.Sea;
import dev.candela.weather.server.RainGrid;
import dev.candela.weather.wind.FixedWind;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/**
 * The sea round the player: with the simulation, keyframes of {@link Sea} made on a worker and blended by the weather
 * clock; without it, one that goes by the game's rain and thunder. Client thread only, but for {@link #fetch}.
 */
public final class SeaState {
	/** For tests: "Hw,degW,Hs,degS,Ts[,U]", the sea everywhere: blocks, degrees from +X towards +Z, seconds, blocks/s. */
	private static final String SEA_PROPERTY = "candela.sea";
	/** The weather clock this far outside the keyframes, as after a night slept, is faded over, not followed. */
	private static final int JUMP = 200;
	private static final double FADE_NANOS = 3.0e9;
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela sea");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	/** The wind {@link #sea} was made from: a new one means a new world or seed. */
	private static @Nullable Steering source;
	/** Used by the worker only. */
	private static @Nullable Sea sea;
	private static volatile @Nullable ClimateSnapshot climate;
	/** For the simulated wind on the water at the player, and that wind this tick. */
	private static @Nullable Large flow;
	private static final double[] GROUND = new double[2];
	/** The keyframes blended, the one after, and what was shown when the clock jumped. */
	private static Sea.@Nullable Frame from, to, next, old;
	private static @Nullable CompletableFuture<Sea.Frame[]> running;
	private static long last, faded;
	/** The sea of {@code candela.waveWind}, eased, and when. */
	private static double strength, angle;
	private static long eased;

	private SeaState() {
	}

	/** On the client tick, after {@link LocalWeather#tick}. */
	public static void tick(@Nullable ClientLevel level, @Nullable Player player) {
		Steering wind = LocalWeather.steering();
		if (level == null || player == null || wind == null) {
			source = null;
			sea = null;
			flow = null;
			drop();
			old = null;
			return;
		}
		if (wind != source) {
			source = wind;
			sea = new Sea(wind, wind, SeaState::farWater);
			flow = new Large(wind);
			drop();
			old = null;
		}
		climate = LocalWeather.climate();
		long now = clock(level);
		int x = Math.floorDiv(player.getBlockX(), Sea.SPACING) - Sea.SIDE / 2;
		int z = Math.floorDiv(player.getBlockZ(), Sea.SPACING) - Sea.SIDE / 2;
		if (to != null && (Math.abs(x - to.x()) > 1 || Math.abs(z - to.z()) > 1)) {
			// Teleported: what was shown belongs somewhere else.
			drop();
			old = null;
		} else if (to != null && (now < from.time() - JUMP || now > to.time() + JUMP)) {
			old = snapshot(last);
			drop();
		}
		last = now;
		if (running != null && running.isDone()) take();
		if (next != null && now >= to.time()) {
			from = to;
			to = next;
			next = null;
		}
		// Not before the worker has made the lows here: the first time takes long.
		if (to != null) Sea.ground(wind, flow, now, player.getX(), player.getZ(), GROUND);
		// As the sky, not before the world's own clock is known.
		boolean told = !DecidedFeed.deciding(level) || RainGrid.INSTANCE.active();
		if (running == null && told && LocalWeather.climateReady() && FarAir.ready()) {
			long start = Math.floorDiv(now, Sea.KEY) * Sea.KEY;
			if (to == null) make(x, z, start, start + Sea.KEY);
			else if (next == null) make(x, z, to.time() + Sea.KEY);
		}
	}

	/** The {@link Sea#VALUES} of the sea at a place now; calm until the first keyframes are made. */
	public static float[] node(double x, double z) {
		float[] out = raw(x, z);
		Sea.settle(out);
		return out;
	}

	/** As {@link #node}, not yet settled: what is blended further, as on the GPU. */
	public static float[] raw(double x, double z) {
		float[] out = new float[Sea.VALUES];
		Minecraft client = Minecraft.getInstance();
		ClientLevel level = client.level;
		String set = System.getProperty(SEA_PROPERTY);
		String wind = System.getProperty(WaveWind.WIND_PROPERTY);
		if (set != null) {
			forced(set, out);
		} else if (wind != null) {
			windOnly(wind, out);
		} else if (level != null && !Settings.simulated()) {
			light(level, out);
		} else if (level != null) {
			// In double: a float holds no single ticks in an old world.
			shown(x, z, clock(level) + (double) client.getDeltaTracker().getGameTimeDeltaPartialTick(false), out);
		}
		return out;
	}

	/** Whether {@link #node} tells a sea, and not only calm because none is made yet. */
	static boolean ready() {
		return System.getProperty(SEA_PROPERTY) != null || System.getProperty(WaveWind.WIND_PROPERTY) != null
			|| !Settings.simulated() || to != null || old != null;
	}

	/** The wind that goes with the sea at a place, before the land changes it: x and z in blocks a second. */
	public static void wind(double x, double z, double[] out) {
		String set = System.getProperty(SEA_PROPERTY);
		if (set != null || System.getProperty(WaveWind.WIND_PROPERTY) != null) {
			double speed = raw(x, z)[Sea.SPEED];
			double towards = set != null ? Math.toRadians(Double.parseDouble(set.split(",")[1])) : angle;
			out[0] = speed * Math.cos(towards);
			out[1] = speed * Math.sin(towards);
			return;
		}
		FixedWind.Velocity steady = FixedWind.get();
		boolean simulated = Settings.simulated();
		out[0] = !simulated ? 4 : steady != null ? steady.x() : GROUND[0];
		out[1] = !simulated ? 0 : steady != null ? steady.z() : GROUND[1];
	}

	/** Blocks of open water upwind of a place, for waves that travel towards (east, south). */
	public static double fetch(ClimateSnapshot land, double x, double z, double east, double south) {
		double length = Math.max(1.0e-9, Math.hypot(east, south));
		return Fetch.reach((px, pz) -> farWater(land, px, pz), x, z, -east / length, -south / length);
	}

	/** The share of water far off by the land known now, all of it while none is. */
	static double farWater(double x, double z) {
		ClimateSnapshot land = climate;
		return land == null ? 1 : farWater(land, x, z);
	}

	/** The far water as the weather's core has it; land nobody has looked at counts as sea. */
	private static double farWater(ClimateSnapshot land, double x, double z) {
		double near = Math.min(1, land.water(x, z) + 1 - land.known(x, z));
		return FarAir.present() ? FarAir.water(x, z, near) : near;
	}

	/** The sky's clock: with the nights slept through only where Candela decides this world. */
	static long clock(ClientLevel level) {
		long time = level.getGameTime();
		return DecidedFeed.deciding(level) ? RainGrid.INSTANCE.clock(time) : time;
	}

	private static void drop() {
		from = to = next = null;
		running = null;
		Arrays.fill(GROUND, 0);
	}

	private static void make(int x, int z, long... times) {
		Sea worked = sea;
		running = CompletableFuture.supplyAsync(() -> {
			long start = System.nanoTime();
			Sea.Frame[] frames = new Sea.Frame[times.length];
			for (int i = 0; i < times.length; i++) frames[i] = worked.frame(times[i], x, z);
			WeatherCosts.add(WeatherCosts.Part.SEA, System.nanoTime() - start);
			return frames;
		}, WORKER).whenComplete((frames, failure) -> {
			if (failure != null) Candela.LOGGER.error("The sea could not be worked out", failure);
		});
	}

	/** The first make is of two keyframes, every later one of the next. A failed one stays, and is not tried again. */
	private static void take() {
		if (running.isCompletedExceptionally()) return;
		Sea.Frame[] made = running.join();
		running = null;
		if (made.length == 1) {
			next = made[0];
			return;
		}
		from = made[0];
		to = made[1];
		if (old != null) faded = System.nanoTime();
	}

	private static void shown(double x, double z, double now, float[] out) {
		if (to == null) {
			if (old != null) old.blend(x, z, out);
			return;
		}
		float[] other = new float[Sea.VALUES];
		from.blend(x, z, out);
		to.blend(x, z, other);
		blend(out, other, Math.clamp((now - from.time()) / Sea.KEY, 0, 1));
		if (old == null) return;
		double share = (System.nanoTime() - faded) / FADE_NANOS;
		if (share >= 1) {
			old = null;
			return;
		}
		old.blend(x, z, other);
		blend(out, other, 1 - share);
	}

	private static void blend(float[] into, float[] towards, double share) {
		for (int i = 0; i < into.length; i++) into[i] += (float) ((towards[i] - into[i]) * share);
	}

	private static Sea.Frame snapshot(long now) {
		float[] nodes = new float[Sea.SIDE * Sea.SIDE * Sea.VALUES], one = new float[Sea.VALUES];
		for (int i = 0; i < Sea.SIDE * Sea.SIDE; i++) {
			shown((to.x() + i % Sea.SIDE) * (double) Sea.SPACING, (to.z() + i / Sea.SIDE) * (double) Sea.SPACING, now, one);
			System.arraycopy(one, 0, nodes, i * Sea.VALUES, Sea.VALUES);
		}
		return new Sea.Frame(now, to.x(), to.z(), nodes);
	}

	/** With no speed told: the one that would raise this wind's sea over long, open water. */
	private static void forced(String set, float[] out) {
		double[] told = Arrays.stream(set.split(",")).mapToDouble(Double::parseDouble).toArray();
		put(out, 0, told[0], Math.toRadians(told[1]));
		put(out, Sea.SWELL, told[2], Math.toRadians(told[3]));
		out[Sea.SPEED] = (float) (told.length > 5 ? told[5] : Math.sqrt(told[0] / 0.0224));
		out[Sea.PERIOD] = (float) (told[2] * told[2] * told[4]);
	}

	/** "s,angle" of the ripples' test wind: its strength 0 to 2 and radians, eased over 3 seconds. */
	private static void windOnly(String set, float[] out) {
		String[] told = set.split(",");
		long now = System.nanoTime();
		double share = Boolean.getBoolean(WaveWind.SNAP_PROPERTY) ? 1 : 1 - Math.exp(-(now - eased) / FADE_NANOS);
		eased = now;
		strength += (Double.parseDouble(told[0]) - strength) * share;
		angle += Math.IEEEremainder(Double.parseDouble(told[1]) - angle, Math.PI * 2) * share;
		double height = strength < 0.5 ? strength * 0.6 : strength < 1 ? strength - 0.2 : 0.8 + (strength - 1) * 2.2;
		put(out, 0, height, angle);
		out[Sea.SPEED] = (float) (2.5 + 4 * Math.min(strength, 1) + 8 * Math.max(strength - 1, 0));
	}

	/** One sea of this height towards this way, into the eight energies from {@code first}. */
	private static void put(float[] out, int first, double height, double radians) {
		double[] shares = new double[Sea.HEADINGS];
		Sea.spread(Math.cos(radians), Math.sin(radians), height * height, shares, 0);
		for (int i = 0; i < shares.length; i++) out[first + i] = (float) shares[i];
	}

	/** Ultra light: nothing is simulated, and the sea goes one way. */
	private static void light(ClientLevel level, float[] out) {
		double height = 0.2 + 0.2 * level.getRainLevel(1) + 0.2 * level.getThunderLevel(1);
		out[0] = (float) (height * height);
		out[Sea.SPEED] = 4;
	}
}
