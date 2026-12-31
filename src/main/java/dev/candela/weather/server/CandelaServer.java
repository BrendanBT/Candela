package dev.candela.weather.server;

import dev.candela.weather.forecast.WeatherPayload;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;

/** The server part: weather seed and forecast. Nothing reachable from here may use a client class. */
public final class CandelaServer implements ModInitializer {
	@Override
	public void onInitialize() {
		ServerConfig.load(FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER);
		PayloadTypeRegistry.clientboundPlay().register(WeatherPayload.TYPE, WeatherPayload.CODEC);
		ServerTickEvents.END_SERVER_TICK.register(ForecastSync::tick);
		ServerTickEvents.START_SERVER_TICK.register(RainGrid.INSTANCE::tick);
		// At once, so a joining client does not first draw with its stand-in seed.
		ServerPlayConnectionEvents.JOIN.register((listener, sender, server) -> ForecastSync.join(listener.getPlayer()));
		ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> ForecastSync.forget(listener.getPlayer().getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			ForecastSync.clear();
			RainGrid.INSTANCE.stop();
		});
	}
}
