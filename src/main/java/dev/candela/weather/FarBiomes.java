package dev.candela.weather;

import net.minecraft.core.Holder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/** The biome of any place in the integrated server's world, loaded or not. One thread at a time. */
final class FarBiomes {
	private final ServerChunkCache source;
	private final ServerLevel level;
	private @Nullable NoiseBiomeResolver resolver;

	private FarBiomes(ServerLevel level) {
		this.level = level;
		this.source = level.getChunkSource();
	}

	/** Null without an integrated server. Client main thread only. */
	static @Nullable FarBiomes of(ClientLevel level) {
		var server = Minecraft.getInstance().getSingleplayerServer();
		ServerLevel served = server == null ? null : server.getLevel(level.dimension());
		return served == null ? null : new FarBiomes(served);
	}

	static FarBiomes of(ServerLevel served) {
		return new FarBiomes(served);
	}

	/** The generator's own height of a column, without generating it: the ground, or the water over it. */
	int height(int x, int z, Heightmap.Types type) {
		return source.getGenerator().getFirstFreeHeight(x, z, type, level, source.randomState());
	}

	/** Worked out from the world's noise: generates and loads nothing. */
	Holder<Biome> at(int x, int y, int z) {
		if (resolver == null) resolver = source.getGenerator().getBiomeSource().createUncachedResolver(source.randomState());
		return resolver.getNoiseBiome(x >> 2, y >> 2, z >> 2);
	}
}
