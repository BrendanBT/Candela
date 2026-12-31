package dev.candela.weather.span;

import dev.candela.weather.model.Moment;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * Chooses between the built in weather and the simulation. While the simulation is off (the low tiers) it holds no
 * frames and starts no work. Call from one thread.
 */
public final class AtmosphereSystem {
	private final Executor worker;
	private final Supplier<SpanBuilder> builders;
	private final WeatherSource classic;
	private SimulatedSource simulation;
	private volatile boolean building;
	private long nextBuild;
	private volatile double milliseconds;

	public AtmosphereSystem(Executor worker, Supplier<SpanBuilder> builders, WeatherSource classic) {
		this.worker = worker;
		this.builders = builders;
		this.classic = classic;
	}

	public void setSimulated(boolean simulated) {
		if (simulated == (simulation != null)) return;
		simulation = simulated ? new SimulatedSource(builders.get()) : null;
		if (simulated) simulation.between(() -> LockSupport.parkNanos(1_000_000));
		building = false;
		nextBuild = 0;
	}

	public boolean simulated() {
		return simulation != null;
	}

	/** The next keyframe is built at once. */
	public void hurry() {
		nextBuild = 0;
	}

	public void tick(Moment now, double x, double z) {
		SimulatedSource target = simulation;
		if (target == null || building || now.gameTime() < nextBuild && nextBuild - now.gameTime() <= SimulatedSource.INTERVAL) {
			return;
		}
		nextBuild = now.gameTime() + SimulatedSource.INTERVAL;
		building = true;
		try {
			worker.execute(() -> {
				long start = System.nanoTime();
				try {
					target.advance(now, x, z);
					milliseconds = (System.nanoTime() - start - target.takePaused()) / 1.0e6;
				} finally {
					building = false;
				}
			});
		} catch (RejectedExecutionException e) {
			building = false;
		}
	}

	/** How long the last keyframe took on the worker. */
	public double buildMilliseconds() {
		return milliseconds;
	}

	/** The simulation once it has a sky to show, else the built in weather. */
	public WeatherSource source() {
		SimulatedSource current = simulation;
		return current != null && current.latest() != null ? current : classic;
	}
}
