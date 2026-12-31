package dev.candela.weather.cloud;

import dev.candela.Candela;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherMap;
import dev.candela.weather.SkyWind;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Rebuilds the decks on a worker, one at a time and in turn. Called from the render thread only. */
final class CloudScheduler {
	/** Blocks the upper decks reach at most, inside the far plane. */
	private static final double UPPER_REACH = 1800;
	static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela clouds");
		thread.setDaemon(true);
		return thread;
	});

	private final CloudDeckState[] decks;
	private @Nullable Future<CloudBuild.@Nullable Built> job;
	private @Nullable CloudDeckState building;
	/** Kinds forced by a test, or null for the weather's choice. */
	CloudKind @Nullable [] only;

	CloudScheduler(CloudDeckState[] decks) {
		this.decks = decks;
	}

	void cancel() {
		if (job != null) job.cancel(false);
		job = null;
		building = null;
	}

	/** Starts at most one rebuild: a deck that is out of place first, else the one that has waited longest. */
	void request(CloudQuality quality, SkyWind wind, WeatherMap from, WeatherMap to, double time, long gameTime,
			Vec3 camera, int range, boolean flat) {
		for (CloudDeckState deck : decks) {
			if (!quality.has(deck.layer) && deck != building) deck.release();
		}
		if (job != null) return;
		CloudBuild next = null;
		CloudDeckState chosen = null;
		long waited = -1;
		for (int i = decks.length - 1; i >= 0; i--) {
			CloudDeckState deck = decks[i];
			if (!quality.has(deck.layer) || deck.pass.busy()) continue;
			CloudLayer layer = deck.layer;
			int cell = CloudBuild.cell(layer, quality);
			int cellX = (int) Math.floor((camera.x - wind.offsetX(layer.wind(), time)) / cell);
			int cellZ = (int) Math.floor((camera.z - wind.offsetZ(layer.wind(), time)) / cell);
			double reach = range * 16.0 * quality.range();
			if (layer != CloudLayer.LOW) reach = Math.min(reach, UPPER_REACH);
			int radius = (int) Math.ceil(reach / cell) + 1;
			CloudBuild last = deck.shown == null ? null : deck.shown.from();
			// What is shown stays up while another level or place is built. The faster upper winds may drift a few cells.
			int slack = layer == CloudLayer.LOW ? 0 : 3;
			boolean stale = last == null || Math.abs(last.hubX() - cellX) > slack || Math.abs(last.hubZ() - cellZ) > slack
				|| last.radius() != radius || last.flat() != flat || last.quality() != quality || last.only() != only;
			long due = gameTime - deck.requested;
			if (!stale && due >= 0 && due < quality.refresh()) continue;
			long rank = stale ? Long.MAX_VALUE : due < 0 ? 0 : due;
			if (rank <= waited) continue;
			waited = rank;
			chosen = deck;
			next = new CloudBuild(layer, quality, LocalWeather.seed(), wind, from, to, time, cellX, cellZ, radius, flat, only);
		}
		if (next == null) return;
		chosen.requested = gameTime;
		building = chosen;
		CloudBuild build = next;
		CloudBuild.Built previous = chosen.shown;
		job = WORKER.submit(() -> build.run(previous));
	}

	void collect(SkyWind wind) {
		if (job == null || !job.isDone()) return;
		try {
			CloudBuild.Built built = job.get();
			if (built != null && built.from().wind() == wind) {
				building.arriving = built;
				building.pass.begin(built.mesh());
			} else if (built != null) {
				built.mesh().recycle();
			}
		} catch (ExecutionException e) {
			Candela.LOGGER.warn("Cloud mesh failed", e.getCause());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		job = null;
		building = null;
	}
}
