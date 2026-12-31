package dev.candela.weather.forecast;

import java.util.OptionalLong;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * What the server last said about the weather. Read only: the server decides, the client draws. Empty on a server
 * without Candela.
 */
public final class ClientForecast {
	private static volatile WeatherPayload latest;

	private ClientForecast() {
	}

	public static OptionalLong seed(ClientLevel level) {
		WeatherPayload payload = of(level);
		return payload == null ? OptionalLong.empty() : OptionalLong.of(payload.seed());
	}

	public static Forecast forecast(ClientLevel level) {
		WeatherPayload payload = of(level);
		return payload == null ? Forecast.UNKNOWN : payload.forecast();
	}

	private static WeatherPayload of(ClientLevel level) {
		WeatherPayload payload = latest;
		return payload != null && payload.dimension().equals(level.dimension().identifier()) ? payload : null;
	}

	static void accept(WeatherPayload payload) {
		latest = payload;
	}
}
