package dev.candela.weather.server;

import com.mojang.serialization.Codec;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;

/** A dimension's weather seed, stored on first use so a later change of rule never changes an existing world. */
public final class WeatherSeedData extends SavedData {
	// The data fixer type only has to exist: no vanilla fix touches our fields.
	private static final SavedDataType<WeatherSeedData> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath("candela", "weather_seed"), () -> new WeatherSeedData(0L),
		Codec.LONG.fieldOf("seed").xmap(WeatherSeedData::new, data -> data.seed).codec(), DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private final long seed;

	private WeatherSeedData(long seed) {
		this.seed = seed;
	}

	public static long of(ServerLevel level) {
		SavedDataStorage storage = level.getDataStorage();
		WeatherSeedData data = storage.get(TYPE);
		if (data == null) {
			data = new WeatherSeedData(ServerConfig.randomSeed ? ThreadLocalRandom.current().nextLong()
				: SeedRule.derive(level.getSeed(), level.dimension().identifier().toString()));
			storage.set(TYPE, data);
			data.setDirty();
		}
		return data.seed;
	}
}
