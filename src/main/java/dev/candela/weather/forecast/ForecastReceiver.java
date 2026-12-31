package dev.candela.weather.forecast;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Listens for the server's weather. The payload type itself is registered by the server part, which runs first. */
public final class ForecastReceiver implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientPlayNetworking.registerGlobalReceiver(WeatherPayload.TYPE, (payload, context) -> ClientForecast.accept(payload));
		// Nothing of one world's weather carries over to the next server.
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> ClientForecast.accept(null));
	}
}
