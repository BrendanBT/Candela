package dev.candela.weather.server;

import dev.candela.weather.forecast.Forecast;
import dev.candela.weather.forecast.WeatherPayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.saveddata.WeatherData;

/** Sends each client that listens the weather of its dimension, when that changes. Server thread only. */
public final class ForecastSync {
	private static final int INTERVAL = 20;
	private static final int STEPS = 4;
	private static final Map<UUID, WeatherPayload> SENT = new HashMap<>();

	private ForecastSync() {
	}

	static void tick(MinecraftServer server) {
		if (server.getTickCount() % INTERVAL != 0) {
			return;
		}
		Map<ServerLevel, WeatherPayload> current = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			// A client without Candela never asks for this, and gets nothing.
			if (ServerPlayNetworking.canSend(player, WeatherPayload.TYPE)) {
				send(player, current.computeIfAbsent(player.level(), ForecastSync::payload));
			}
		}
	}

	static void join(ServerPlayer player) {
		if (ServerPlayNetworking.canSend(player, WeatherPayload.TYPE)) {
			send(player, payload(player.level()));
		}
	}

	private static void send(ServerPlayer player, WeatherPayload payload) {
		if (!payload.equals(SENT.put(player.getUUID(), payload))) {
			ServerPlayNetworking.send(player, payload);
		}
	}

	public static WeatherPayload payload(ServerLevel level) {
		return new WeatherPayload(level.dimension().identifier(), WeatherSeedData.of(level), forecast(level));
	}

	private static Forecast forecast(ServerLevel level) {
		if (!ServerConfig.seededTimers || !level.canHaveWeather()) {
			return Forecast.UNKNOWN;
		}
		if (RainGrid.INSTANCE.active() && level.dimension() == Level.OVERWORLD) {
			return RainGrid.INSTANCE.forecast(level, STEPS);
		}
		if (!level.getGameRules().get(GameRules.ADVANCE_WEATHER)) {
			return new Forecast(true, List.of());
		}
		MinecraftServer server = level.getServer();
		int cycles = 0;
		for (ServerLevel other : server.getAllLevels()) {
			cycles += other.canHaveWeather() ? 1 : 0;
		}
		WeatherData data = level.getWeatherData();
		ForecastSchedule.Timers timers = new ForecastSchedule.Timers(data.getClearWeatherTime(), data.getThunderTime(),
			data.getRainTime(), data.isThundering(), data.isRaining());
		return new Forecast(true, ForecastSchedule.next(timers, level.getGameTime(), cycles, STEPS, SeededTimers.upcoming(server)));
	}

	static void forget(UUID player) {
		SENT.remove(player);
	}

	static void clear() {
		SENT.clear();
	}
}
