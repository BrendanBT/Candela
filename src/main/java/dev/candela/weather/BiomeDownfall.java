package dev.candela.weather;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import dev.candela.Candela;
import net.minecraft.world.level.biome.Biome;

/**
 * A biome's downfall, which vanilla keeps in a private record that an accessor mixin cannot name. 26.4 ships
 * unobfuscated, so the names hold outside development too. Read once per biome. Any thread.
 */
public final class BiomeDownfall {
	private static final Map<Biome, Float> KNOWN = new ConcurrentHashMap<>();

	private static boolean failed;

	private BiomeDownfall() {
	}

	public static float of(Biome biome) {
		Float known = KNOWN.get(biome);
		if (known == null) {
			known = read(biome);
			KNOWN.put(biome, known);
		}
		return known;
	}

	/** Biomes belong to one connection, so drop them with the level. */
	static void clear() {
		KNOWN.clear();
	}

	private static float read(Biome biome) {
		try {
			Field field = Biome.class.getDeclaredField("climateSettings");
			field.setAccessible(true);
			Object climate = field.get(biome);
			Method method = climate.getClass().getDeclaredMethod("downfall");
			method.setAccessible(true);
			return (float) method.invoke(climate);
		} catch (ReflectiveOperationException e) {
			// Only a visual effect depends on this, so never take the game down for it.
			if (!failed) {
				failed = true;
				Candela.LOGGER.warn("Cannot read a biome's downfall, weather assumes a mild one", e);
			}
			return ClimateSnapshot.NEUTRAL_DOWNFALL;
		}
	}
}
