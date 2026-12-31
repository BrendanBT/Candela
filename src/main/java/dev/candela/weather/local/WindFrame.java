package dev.candela.weather.local;

import dev.candela.weather.LocalWeather;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.model.GroundWind;
import dev.candela.weather.wind.FixedWind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The global values of the moment, shared by the uniform blocks and the CPU query. {@link #current} and {@link #felt} are
 * for the client thread only: they read the camera and {@link LocalWind} and move the one travel. A worker is handed the
 * numbers.
 */
public final class WindFrame {
	/** For tests, shared with the sway: game ticks to use instead of the level's. */
	private static final String TICKS_PROPERTY = "candela.swayTicks";

	private static final WindTravel travel = new WindTravel(WindQuery.TILE);

	private WindFrame() {
	}

	/** The weather's clock, or the ticks a test has set. */
	static double clock(ClientLevel level, double partial) {
		String fixed = System.getProperty(TICKS_PROPERTY);
		return fixed != null ? Double.parseDouble(fixed) : DecidedFeed.clock(level) + partial;
	}

	static double storm(ClientLevel level) {
		return Math.max(0.5 * level.getRainLevel(1), level.getThunderLevel(1));
	}

	static WindQuery.@Nullable Frame current() {
		Minecraft client = Minecraft.getInstance();
		SkyWind wind = LocalWeather.wind();
		if (client.level == null || wind == null) return null;
		double partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		boolean held = System.getProperty(TICKS_PROPERTY) != null;
		double clock = clock(client.level, partial);
		double ticks = held ? clock : client.level.getGameTime() + partial;
		FixedWind.Velocity fixed = FixedWind.get();
		double[] velocity = new double[2];
		if (fixed != null) {
			velocity[0] = fixed.x();
			velocity[1] = fixed.z();
		} else if (LocalWind.active()) {
			velocity[0] = LocalWind.groundX();
			velocity[1] = LocalWind.groundZ();
		} else {
			GroundWind.calm(wind, clock, velocity);
		}
		double driftX, driftZ;
		if (fixed != null) {
			driftX = wrap(fixed.offsetX(ticks));
			driftZ = wrap(fixed.offsetZ(ticks));
		} else if (held) {
			driftX = wrap(velocity[0] * ticks / 20);
			driftZ = wrap(velocity[1] * ticks / 20);
		} else {
			travel.add(ticks, velocity[0], velocity[1]);
			driftX = travel.x;
			driftZ = travel.z;
		}
		double gust = LocalWind.active() && !held ? LocalWind.gustiness()
			: wind.gustiness(WindLayer.LOW, clock, storm(client.level));
		Vec3 camera = client.gameRenderer.mainCamera().position();
		return new WindQuery.Frame(velocity[0], velocity[1], gust, driftX, driftZ, camera.x, camera.z);
	}

	/** The ground wind before the land: blocks a second east and south, gustiness, and its travel east and south. */
	public static double @Nullable [] felt() {
		WindQuery.Frame now = current();
		return now == null ? null : new double[] {now.windX(), now.windZ(), now.gust(), now.driftX(), now.driftZ()};
	}

	static double wrap(double value) {
		return value - Math.floor(value / WindQuery.TILE) * WindQuery.TILE;
	}
}
