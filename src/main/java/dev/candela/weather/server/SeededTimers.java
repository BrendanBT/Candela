package dev.candela.weather.server;

import com.mojang.serialization.Codec;
import dev.candela.weather.WeatherNoise;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.RandomSource;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * The seeded sequence behind the weather lengths: the n-th length of a kind depends only on the overworld's weather
 * seed. Vanilla shares its weather timers between dimensions, so there is one count of drawn lengths per world.
 */
public final class SeededTimers extends SavedData {
	private static final SavedDataType<SeededTimers> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath("candela", "weather_timers"), SeededTimers::new,
		Codec.INT.listOf().fieldOf("drawn").xmap(SeededTimers::new, SeededTimers::drawn).codec(), DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private final int[] drawn = new int[TimerKind.values().length];

	private SeededTimers() {
	}

	private SeededTimers(List<Integer> saved) {
		for (int i = 0; i < Math.min(drawn.length, saved.size()); i++) {
			drawn[i] = saved.get(i);
		}
	}

	private List<Integer> drawn() {
		List<Integer> list = new ArrayList<>();
		for (int count : drawn) {
			list.add(count);
		}
		return list;
	}

	private static SeededTimers of(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(TYPE);
	}

	/** Length number {@code index} of a kind, drawn from vanilla's provider with our own random numbers. */
	public static int length(long seed, TimerKind kind, int index) {
		long mixed = WeatherNoise.mix(WeatherNoise.mix(seed + kind.ordinal()) ^ index);
		return kind.provider().sample(RandomSource.create(mixed));
	}

	/** In place of vanilla's draw. */
	public static int next(MinecraftServer server, TimerKind kind, IntProvider vanilla, RandomSource random) {
		if (!ServerConfig.seededTimers) {
			return vanilla.sample(random);
		}
		SeededTimers timers = of(server);
		int length = length(WeatherSeedData.of(server.overworld()), kind, timers.drawn[kind.ordinal()]++);
		timers.setDirty();
		return length;
	}

	/** The lengths still to come, without drawing them. */
	static ForecastSchedule.Lengths upcoming(MinecraftServer server) {
		SeededTimers timers = of(server);
		long seed = WeatherSeedData.of(server.overworld());
		return (kind, ahead) -> length(seed, kind, timers.drawn[kind.ordinal()] + ahead);
	}
}
