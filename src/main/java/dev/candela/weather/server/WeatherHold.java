package dev.candela.weather.server;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** All that the decided weather must save. The rest follows from game time. */
final class WeatherHold extends SavedData {
	private static final Codec<WeatherHold> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		Codec.LONG.fieldOf("commanded_until").forGetter(hold -> hold.commandedUntil),
		Codec.BOOL.fieldOf("rain").forGetter(hold -> hold.rain),
		Codec.BOOL.fieldOf("thunder").forGetter(hold -> hold.thunder),
		Codec.LONG.fieldOf("held_until").forGetter(hold -> hold.heldUntil),
		Codec.LONG.fieldOf("lag").forGetter(hold -> hold.lag),
		Codec.BOOL.optionalFieldOf("simulated", false).forGetter(hold -> hold.simulated)).apply(instance, WeatherHold::new));
	private static final SavedDataType<WeatherHold> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath("candela", "weather_hold"), WeatherHold::new, CODEC,
		DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	/** A test's order rules until this game time, with this rain and thunder. */
	long commandedUntil;
	boolean rain;
	boolean thunder;
	/** Read by nothing; kept so that saves load. */
	long heldUntil;
	/** Game time less the weather's clock; slept nights take from it. */
	long lag;
	/** The game's weather data holds the simulation's state. */
	boolean simulated;

	private WeatherHold() {
	}

	private WeatherHold(long commandedUntil, boolean rain, boolean thunder, long heldUntil, long lag, boolean simulated) {
		this.commandedUntil = commandedUntil;
		this.rain = rain;
		this.thunder = thunder;
		this.heldUntil = heldUntil;
		this.lag = lag;
		this.simulated = simulated;
	}

	static WeatherHold of(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(TYPE);
	}
}
