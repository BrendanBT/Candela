package dev.candela.weather.cave;

import dev.candela.Candela;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.local.WindFrame;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Every {@link #EVERY} ticks sends the newest solve and the time to the worker, which makes the next state. */
final class CaveAirJob {
	private static final int EVERY = 10;

	/** Set by tests; null takes the weather model. */
	static volatile @Nullable Outside fixed;
	/** What the last step was made from, for the tests. */
	static volatile OutsideModel.@Nullable Input lastInput;

	private volatile @Nullable CaveState state;
	private final CaveAirSolver solver = new CaveAirSolver();
	private volatile boolean busy;
	private long last = Long.MIN_VALUE;

	@Nullable CaveState state() {
		return state;
	}

	void tick(ClientLevel level, Vec3 eye, @Nullable CaveModel model) {
		long now = level.getGameTime();
		if (model == null || busy || last != Long.MIN_VALUE && now - last < EVERY) return;
		double seconds = last == Long.MIN_VALUE ? 0 : Math.max(0, now - last) / 20.0;
		last = now;
		busy = true;
		double[] air = WindFrame.felt();
		OutsideModel.Input input = fixed != null ? null : new OutsideModel.Input(LocalWeather.seed(), LocalWeather.steering() != null ? LocalWeather.steering() : LocalWeather.wind(),
			LocalWeather.climate(), DecidedFeed.clock(level), level.getOverworldClockTime(), level.getRainLevel(1), level.getThunderLevel(1),
			eye.x, eye.z, air == null ? 0 : air[0], air == null ? 0 : air[1]);
		lastInput = input;
		Util.backgroundExecutor().execute(new Step(this, model, input, fixed, seconds));
	}

	private record Step(CaveAirJob job, CaveModel model, OutsideModel.@Nullable Input input, @Nullable Outside given,
			double seconds) implements Runnable {
		@Override
		public void run() {
			try {
				job.state = job.solver.step(model, given != null ? given : OutsideModel.at(input), seconds);
			} catch (RuntimeException e) {
				Candela.LOGGER.warn("Cave air failed", e);
			} finally {
				job.busy = false;
			}
		}
	}
}
