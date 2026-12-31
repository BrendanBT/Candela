package dev.candela.weather.local;

import dev.candela.weather.LocalWeather;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.model.GroundWind;
import dev.candela.weather.wind.FixedWind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** The ground wind at any place as it was at one moment, for the debug views. Taken on the client thread, asked on any. */
public final class DebugWind {
	private final ClimateLandform land;
	private final double dayTicks, clear;
	private final boolean mountains, fixed;
	private final @Nullable WindField near;
	private final WindQuery.Frame frame;
	private final Vec3 eye;

	private DebugWind(WindQuery.Frame frame, ClientLevel level) {
		this.frame = frame;
		land = new ClimateLandform(LocalWeather.climate());
		dayTicks = level.getOverworldClockTime() % 24000;
		clear = 1 - level.getRainLevel(1);
		mountains = AtmosphereFeed.wanted();
		fixed = FixedWind.get() != null;
		near = LocalWind.field();
		eye = Minecraft.getInstance().gameRenderer.mainCamera().position();
	}

	public static @Nullable DebugWind now() {
		WindQuery.Frame frame = WindFrame.current();
		return frame == null ? null : new DebugWind(frame, Minecraft.getInstance().level);
	}

	/**
	 * Blocks a second east and south into {@code out}: the solved field close by, the land's bending farther out.
	 * {@code flow} gives the ground wind of each place at a weather clock time; without it the player's holds everywhere.
	 */
	public void ground(@Nullable GroundWind flow, long time, double x, double z, double[] out) {
		out[0] = frame.windX();
		out[1] = frame.windZ();
		if (flow != null && !fixed) flow.at(time, x, z, out);
		LargeWind.at(land, x, z, out[0], out[1], dayTicks, mountains, clear, out);
		double away = Math.max(Math.abs(x - eye.x), Math.abs(z - eye.z));
		if (near != null && away < 60) {
			Wind close = WindQuery.at(near, frame, x, eye.y, z);
			double share = Math.min(1, (60 - away) / 30);
			out[0] += (close.x() - out[0]) * share;
			out[1] += (close.z() - out[1]) * share;
		}
	}
}
