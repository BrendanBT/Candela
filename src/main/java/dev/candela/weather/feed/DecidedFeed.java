package dev.candela.weather.feed;

import com.mojang.brigadier.Command;
import dev.candela.Settings;
import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.Steering;
import dev.candela.weather.WindLayer;
import dev.candela.weather.model.ClimateRows;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.Ground;
import dev.candela.weather.model.Large;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Outlook;
import dev.candela.weather.model.Sources;
import dev.candela.weather.server.RainGrid;
import java.util.Locale;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/**
 * The client's share of deciding its own world's weather: it tells the rain grid the climate of the land, at every
 * weather level but Ultra light, and answers /candela weather. Client thread.
 */
public final class DecidedFeed {
	private static volatile @Nullable ClimateSnapshot climate;
	/** The newest climate there was: a build under way goes on with it when {@link #climate} is taken away. */
	private static volatile @Nullable ClimateSnapshot last;
	private static final ForestTiles woods = new ForestTiles();
	private static final Ground ground = new ClimateGround(() -> last, woods);
	private static final String[] WINDS = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
	private static final String[] FRONTS = {"", "warm", "cold", "occluded"};

	/** For the game tests only: their suites order the sky they judge, so the game's switches decide there. */
	public static volatile boolean testUndecided;

	private DecidedFeed() {
	}

	/** Whether the client's world is its own program's overworld. */
	public static boolean deciding(ClientLevel level) {
		var server = Minecraft.getInstance().getSingleplayerServer();
		return server != null && RainGrid.INSTANCE.simulates(server) && level.dimension() == Level.OVERWORLD;
	}

	/** The time the weather runs on: the game time less the ticks it was held or slept through. */
	public static long clock(ClientLevel level) {
		return deciding(level) ? RainGrid.INSTANCE.clock(level.getGameTime()) : level.getGameTime();
	}

	/** Whether {@link #clock} is known yet: just after a join it may not be. */
	public static boolean told(ClientLevel level) {
		return !deciding(level) || RainGrid.INSTANCE.known();
	}

	/** Belongs on the client tick, after {@link LocalWeather#tick}. */
	public static void tick(@Nullable ClientLevel level, @Nullable Player player) {
		var server = Minecraft.getInstance().getSingleplayerServer();
		if (server == null || !RainGrid.INSTANCE.simulates(server)) {
			RainGrid.INSTANCE.tellClimate(null);
			climate = null;
			DrawnRain.stop();
			return;
		}
		if (level == null || !deciding(level)) DrawnRain.stop();
		// In another dimension the overworld keeps the climate last seen.
		if (level == null || player == null || LocalWeather.wind() == null || !deciding(level)) return;
		climate = last = LocalWeather.climate();
		RainGrid.INSTANCE.tellClimate(LocalWeather.climateReady() ? () -> ground : null);
		DrawnRain.tick(level, player);
	}

	public static void register() {
		// Until the climate is told, the decided world holds the rain it was saved with.
		RainGrid.INSTANCE.expect(() -> Settings.simulated() && !testUndecided);
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
				ClientCommands.literal("candela").then(ClientCommands.literal("weather").executes(context -> {
					for (String line : report()) context.getSource().sendFeedback(Component.literal(line));
					return Command.SINGLE_SUCCESS;
				}))));
	}

	/**
	 * At the player at a game time: pressure, wind east and south, temperature, cover, rain, thunder, and the biome's
	 * usual share of rain; null where Candela does not decide. A pure function of the world and the time.
	 */
	public static double @Nullable [] sample(long now) {
		Minecraft minecraft = Minecraft.getInstance();
		Steering wind = RainGrid.INSTANCE.wind();
		if (minecraft.player == null || wind == null || climate == null) return null;
		double x = minecraft.player.getX(), z = minecraft.player.getZ();
		long dayTime = minecraft.level.getOverworldClockTime() + now - minecraft.level.getGameTime();
		Column column = new Column();
		new ColumnBuilder(sources(wind)).fill(column, new Moment(now, dayTime, 0, 0), x, z);
		float[] row = new float[ClimateRows.VALUES];
		double usual = ground.climate(x, z, row) ? ClimateRows.wet(row, now, ClimateRows.hour(dayTime)) : 0;
		return new double[] {new Large(wind).at(RainGrid.INSTANCE.clock(now), x, z).p, column.windX[Column.SURFACE],
				column.windZ[Column.SURFACE], column.temperature[Column.SURFACE],
				1 - (1 - column.lowCover) * (1 - column.middleCover) * (1 - column.highCover), column.fall, column.thunder,
				usual};
	}

	private static Sources sources(Steering wind) {
		return new Sources(LocalWeather.seed(), wind, ground, Outlook.UNKNOWN, null, true, RainGrid.INSTANCE);
	}

	/** A builder of the decided weather's air, for the client thread; null where Candela does not decide. */
	public static @Nullable ColumnBuilder builder() {
		ClientLevel level = Minecraft.getInstance().level;
		Steering wind = RainGrid.INSTANCE.wind();
		return level == null || wind == null || climate == null || !deciding(level) ? null : new ColumnBuilder(sources(wind));
	}

	/** The weather here, in lines. */
	public static String[] report() {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		Steering wind = RainGrid.INSTANCE.wind();
		if (level == null || minecraft.player == null || wind == null || climate == null || !deciding(level)) {
			return new String[] {"Candela does not decide the weather here."};
		}
		double x = minecraft.player.getX(), z = minecraft.player.getZ();
		long now = level.getGameTime(), dayTime = level.getOverworldClockTime();
		ColumnBuilder builder = new ColumnBuilder(sources(wind));
		Column column = new Column();
		builder.fill(column, new Moment(now, dayTime, 0, 0), x, z);
		Large large = new Large(wind).at(RainGrid.INSTANCE.clock(now), x, z);
		double east = column.windX[Column.SURFACE], south = column.windZ[Column.SURFACE];
		String trend = Math.abs(large.change) < 0.01 ? "steady"
				: (large.change > 0 ? "rising" : "falling") + (Math.abs(large.change) > 0.08 ? " fast" : "");
		String front = "no front near";
		if (large.front != Large.NONE) {
			double speed = Math.max(1, wind.speed(WindLayer.MID, RainGrid.INSTANCE.clock(now)));
			front = large.frontDistance > 0
					? String.format(Locale.ROOT, "%s front in %.0f min", FRONTS[large.front], large.frontDistance / speed / 60)
					: String.format(Locale.ROOT, "%s front passed %.0f blocks ago", FRONTS[large.front], -large.frontDistance);
		}
		boolean wet = column.fall >= 0.2;
		long change = -1;
		boolean state = wet;
		long nextWet = -1, nextDry = -1;
		Column ahead = new Column();
		for (long later = 500; later <= 48000; later += 500) {
			builder.fill(ahead, new Moment(now + later, dayTime + later, 0, 0), x, z);
			boolean then = ahead.fall >= 0.2;
			if (then && !state && nextWet < 0) nextWet = later;
			if (!then && state && nextDry < 0) nextDry = later;
			state = then;
		}
		return new String[] {
			String.format(Locale.ROOT, "Pressure %+.2f, %s. Wind %.1f from %s. %.1f C, dew %.1f C.", large.p, trend,
					Math.hypot(east, south), WINDS[Math.floorMod((int) Math.round(Math.atan2(-south, -east) / (Math.PI / 4)), 8)],
					column.temperature[Column.SURFACE], column.dewPoint[Column.SURFACE]),
			String.format(Locale.ROOT, "Cloud low %.0f %%, middle %.0f %%, high %.0f %%. Rain %.2f, thunder %.2f.",
					100 * column.lowCover, 100 * column.middleCover, 100 * column.highCover, column.fall, column.thunder),
			front + ". Next wet spell " + when(nextWet, wet ? "now" : null) + ", next dry " + when(nextDry, wet ? null : "now") + "."
		};
	}

	private static String when(long ticks, @Nullable String present) {
		if (present != null && ticks < 0) return present;
		return ticks < 0 ? "not within 2 days" : String.format(Locale.ROOT, "in %.0f min", ticks / 1200.0);
	}
}
