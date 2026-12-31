package dev.candela.weather.cave;

import dev.candela.weather.BiomeDownfall;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

/** Numbers each biome for the grid. The client thread adds; any thread reads the published array. */
final class BiomeTable {
	private static final TagKey<Biome> WET = tag("cave_wet"), DRY = tag("cave_dry"), DRIPS = tag("cave_drips"), SPORES = tag("cave_spores");

	private final Map<Holder<Biome>, Short> ids = new HashMap<>();
	private volatile BiomeAir[] table = {BiomeAir.PLAIN};

	private static TagKey<Biome> tag(String name) {
		return TagKey.create(Registries.BIOME, Identifier.fromNamespaceAndPath("candela", name));
	}

	short id(Holder<Biome> biome) {
		Short known = ids.get(biome);
		if (known != null) return known;
		BiomeAir[] next = Arrays.copyOf(table, table.length + 1);
		next[table.length] = read(biome);
		table = next;
		ids.put(biome, (short) (next.length - 1));
		return (short) (next.length - 1);
	}

	BiomeAir[] table() {
		return table;
	}

	private static BiomeAir read(Holder<Biome> holder) {
		String name = holder.unwrapKey().map(key -> key.identifier().getPath()).orElse("unknown");
		float humidity = 0.4F + 0.4F * BiomeDownfall.of(holder.value());
		boolean special = true;
		if (holder.is(WET)) humidity = 0.85F;
		else if (holder.is(DRY)) humidity = 0.3F;
		else if (name.equals("lush_caves")) humidity = 0.9F;
		else if (name.equals("dripstone_caves")) humidity = 0.75F;
		else if (name.equals("deep_dark")) humidity = 0.65F;
		else special = false;
		float celsius = -3 + 20 * holder.value().getBaseTemperature();
		return new BiomeAir(name, humidity, celsius, special, holder.is(DRIPS) || name.equals("dripstone_caves"),
			holder.is(SPORES) || name.equals("lush_caves"));
	}
}
