package dev.candela.weather.forecast;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The weather seed and forecast of one dimension, server to client. */
public record WeatherPayload(Identifier dimension, long seed, Forecast forecast) implements CustomPacketPayload {
	public static final Type<WeatherPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("candela", "weather"));
	public static final StreamCodec<RegistryFriendlyByteBuf, WeatherPayload> CODEC = StreamCodec.of(WeatherPayload::write, WeatherPayload::read);
	private static final int MAX_STEPS = 16;

	@Override
	public Type<WeatherPayload> type() {
		return TYPE;
	}

	private static void write(RegistryFriendlyByteBuf buffer, WeatherPayload payload) {
		buffer.writeIdentifier(payload.dimension);
		buffer.writeLong(payload.seed);
		buffer.writeBoolean(payload.forecast.known());
		buffer.writeByte(payload.forecast.steps().size());
		for (Forecast.Step step : payload.forecast.steps()) {
			buffer.writeLong(step.gameTime());
			buffer.writeBoolean(step.raining());
			buffer.writeBoolean(step.thundering());
		}
	}

	private static WeatherPayload read(RegistryFriendlyByteBuf buffer) {
		Identifier dimension = buffer.readIdentifier();
		long seed = buffer.readLong();
		boolean known = buffer.readBoolean();
		int count = Math.min(buffer.readByte(), MAX_STEPS);
		List<Forecast.Step> steps = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			steps.add(new Forecast.Step(buffer.readLong(), buffer.readBoolean(), buffer.readBoolean()));
		}
		return new WeatherPayload(dimension, seed, new Forecast(known, steps));
	}
}
