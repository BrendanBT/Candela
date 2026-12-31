package dev.candela.weather.feed;

import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;

/**
 * How much of each tile is forest, from the biomes of loaded chunks. Probed on the client thread a tile at a time and
 * read by the worker. A tile never seen counts as open land.
 */
public final class ForestTiles {
	private static final int TILE = 64;
	/** Tiles probed to each side of the player. */
	private static final int REACH = 8;
	private static final int SIDE = REACH * 2 + 1;

	private final ConcurrentHashMap<Long, Float> shares = new ConcurrentHashMap<>();
	private int next;

	public void probe(ClientLevel level, double x, double z) {
		int tileX = Math.floorDiv((int) Math.floor(x), TILE) + next % SIDE - REACH;
		int tileZ = Math.floorDiv((int) Math.floor(z), TILE) + next / SIDE - REACH;
		next = (next + 1) % (SIDE * SIDE);
		int seen = 0, forest = 0;
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		for (int i = 0; i < 4; i++) {
			int blockX = tileX * TILE + 16 + (i & 1) * 32, blockZ = tileZ * TILE + 16 + (i >> 1) * 32;
			if (!level.hasChunk(blockX >> 4, blockZ >> 4)) continue;
			Holder<Biome> biome = level.getBiome(at.set(blockX, level.getSeaLevel() + 8, blockZ));
			seen++;
			if (biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_JUNGLE) || biome.is(BiomeTags.IS_TAIGA)) forest++;
		}
		if (seen > 0) shares.put(key(tileX, tileZ), forest / (float) seen);
	}

	public double share(double x, double z) {
		return shares.getOrDefault(key(Math.floorDiv((int) Math.floor(x), TILE), Math.floorDiv((int) Math.floor(z), TILE)), 0.0F);
	}

	private static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}
}
