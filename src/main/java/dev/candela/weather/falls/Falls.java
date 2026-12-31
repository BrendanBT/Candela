package dev.candela.weather.falls;

import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.particle.Emitter;
import dev.candela.weather.BiomeDownfall;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.local.LocalWind;
import dev.candela.weather.rain.RainState;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The falling water near the player, what it puts into the air ({@link FallWater}, at every quality) and the particle
 * sources it feeds (High and Extreme only). A tick reads a slice of the world, hands changed masks to a worker to group,
 * and twice a second works out both.
 */
public final class Falls {
	/** Wall time a tick's reading may start within; one section more may still finish. */
	private static final long SLICE = 120_000;
	private static final int PLAN_EVERY = 10;
	private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

	private static FallScan scan = new FallScan();
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static volatile @Nullable List<Fall> grouped;
	private static List<Fall> falls = List.of();
	private static List<Emitter> emitters = List.of();
	private static FallWater water = FallWater.NONE;
	private static boolean busy;
	private static int sincePlan, generation;
	/** The last ticks' wall times, and the thread CPU time of all of them. */
	private static final long[] samples = new long[1 << 12];
	private static int sampled;
	private static long cpuNanos;

	private Falls() {
	}

	/** Particle quality High or Extreme. */
	public static boolean enabled() {
		return Feature.PARTICLES.level() >= 3 && Settings.particleDensity > 0;
	}

	public static void tick(@Nullable ClientLevel level, @Nullable Vec3 eye) {
		if (level == null || eye == null) {
			if (world.get() != null) clear();
			return;
		}
		long cpu = THREADS.getCurrentThreadCpuTime(), start = System.nanoTime();
		if (!world.refersTo(level)) {
			clear();
			world = new WeakReference<>(level);
		}
		List<Fall> done = grouped;
		boolean fresh = done != null;
		if (fresh) {
			grouped = null;
			busy = false;
			falls = done;
		}
		if (scan.changed && !busy) {
			scan.changed = false;
			busy = true;
			// Masks are never changed once made, so the worker may have them.
			List<FallMask> copy = new ArrayList<>(scan.masks.values());
			int made = generation;
			Util.backgroundExecutor().execute(() -> {
				List<Fall> result = FallGrouping.group(copy);
				if (made == generation) grouped = result;
			});
		}
		// The water and the sources are worked out on different ticks, so neither adds to the other's time.
		sincePlan = fresh ? 0 : (sincePlan + 1) % PLAN_EVERY;
		if (sincePlan == 0) {
			water = FallWater.of(falls, fall -> weather(level, fall));
		} else if (sincePlan == 1 || sincePlan == PLAN_EVERY / 2) {
			emitters = !enabled() ? List.of() : SprayPlan.plan(falls, eye.x, eye.y, eye.z,
				Feature.PARTICLES.level() >= 4 ? SprayPlan.Level.EXTREME : SprayPlan.Level.HIGH, fall -> weather(level, fall), fall -> openSides(level, fall));
		}
		// Reading gets whatever is left of the tick's slice.
		scan.run(level, (int) Math.floor(eye.x) >> 4, (int) Math.floor(eye.z) >> 4, start + SLICE);
		samples[sampled++ & samples.length - 1] = System.nanoTime() - start;
		cpuNanos += THREADS.getCurrentThreadCpuTime() - cpu;
	}

	private static void clear() {
		generation++;
		scan = new FallScan();
		world = new WeakReference<>(null);
		grouped = null;
		busy = false;
		falls = List.of();
		emitters = List.of();
		water = FallWater.NONE;
	}

	public static void blockChanged(BlockPos pos) {
		if (world.get() != null) scan.mark(pos);
	}

	public static List<Fall> falls() {
		return falls;
	}

	/** What the found falls put into the air; the weather's way in. */
	public static FallWater water() {
		return water;
	}

	public static List<Emitter> emitters() {
		return emitters;
	}

	/** Whole sweeps of the loaded world since the level came; for tests. */
	public static int sweeps() {
		return scan.sweeps;
	}

	/** For tests: starts the timing afresh. */
	public static void resetStats() {
		sampled = 0;
		cpuNanos = 0;
	}

	/** Ticks measured, mean thread CPU ms, and the wall ms that 99 in 100 and all ticks stayed within. */
	public static double[] stats() {
		int n = Math.min(sampled, samples.length);
		if (n == 0) return new double[4];
		long[] sorted = java.util.Arrays.copyOf(samples, n);
		java.util.Arrays.sort(sorted);
		return new double[] {sampled, cpuNanos / 1.0E6 / sampled, sorted[(n - 1) * 99 / 100] / 1.0E6, sorted[n - 1] / 1.0E6};
	}

	private static SprayWeather weather(ClientLevel level, Fall fall) {
		BlockPos foot = BlockPos.containing(fall.centreX(), fall.foot(), fall.centreZ());
		Biome biome = level.getBiome(foot).value();
		double rain = RainState.testStrength;
		if (Double.isNaN(rain)) {
			var source = AtmosphereFeed.source();
			rain = source != null ? source.rain(foot.getX(), foot.getZ(), level.getGameTime())
				: biome.hasPrecipitation() ? level.getRainLevel(1) : 0;
		}
		// The game's 0.15 is where it snows; 0.8 is a mild plain of about 20 degrees.
		double celsius = Math.min(40, (biome.getBaseTemperature() - 0.15) * 30) - Math.max(0, foot.getY() - 80) * 0.0625;
		// The foot is often sheltered by its own cliff; the spray that the wind takes is the part above it.
		double wind = Math.max(LocalWind.sample(fall.centreX(), fall.foot() + 1, fall.centreZ()).speed(),
			LocalWind.sample(fall.centreX(), fall.top() + 2, fall.centreZ()).speed());
		return SprayWeather.of(rain, wind, celsius, BiomeDownfall.of(biome));
	}

	/** Which sides of the fall's box have room, looked at just above the foot: bits +x, -x, +z, -z. */
	private static int openSides(ClientLevel level, Fall fall) {
		int x = (int) Math.floor(fall.centreX()), z = (int) Math.floor(fall.centreZ()), y = fall.foot() + Math.min(1, fall.height() - 1);
		BlockPos[] sides = {new BlockPos(fall.maxX() + 1, y, z), new BlockPos(fall.minX() - 1, y, z), new BlockPos(x, y, fall.maxZ() + 1),
			new BlockPos(x, y, fall.minZ() - 1)};
		int open = 0;
		for (int i = 0; i < 4; i++) {
			if (!level.getBlockState(sides[i]).isSolidRender()) open |= 1 << i;
		}
		return open == 0 ? 15 : open;
	}
}
