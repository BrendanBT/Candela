package dev.candela.weather;

import java.lang.ref.WeakReference;
import dev.candela.weather.feed.AtmosphereFeed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.tags.BiomeTags;
import dev.candela.weather.model.ClimateRows;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Fills the climate tiles from chunks the client already has, and the rest from far land. Never requests a chunk.
 * Client main thread only.
 */
public final class ClimateProbe {
	public static final int BUDGET = 64;
	/** Window positions looked at per tick, most of which are fresh and cost only an array read. */
	private static final int VISITS = 512;
	private static final int REPROBE_TICKS = 6000;
	private static final int COLUMNS = 4;

	/** Larger while the weather is simulated, which also reads far land. */
	private ClimateTiles tiles = new ClimateTiles();
	private final FarClimate far = new FarClimate();
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private WeakReference<ClientLevel> world = new WeakReference<>(null);
	private int tick, cursor, probes;

	/** Call once per client tick with the player's position. */
	public void tick(ClientLevel level, double x, double z) {
		if (!world.refersTo(level)) {
			world = new WeakReference<>(level);
			tiles.clear();
			BiomeDownfall.clear();
			far.clear();
			cursor = 0;
		}
		tick++;
		if (far.filling()) {
			far.tick(level, tiles, (int) Math.floor(x), (int) Math.floor(z), tick);
			return;
		}
		boolean wide = AtmosphereFeed.wanted();
		ClimateTiles before = null;
		if (wide != (tiles.side == ClimateTiles.FAR_SIDE)) {
			before = tiles;
			tiles = new ClimateTiles(wide ? ClimateTiles.FAR_SIDE : ClimateTiles.SIDE);
			far.clear();
			cursor = 0;
		}
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		tiles.moveTo(Math.floorDiv(blockX, ClimateTiles.TILE) - tiles.side / 2,
			Math.floorDiv(blockZ, ClimateTiles.TILE) - tiles.side / 2);
		if (before != null) tiles.keep(before);
		probes = 0;
		// In the game's own world the generator tells all of it: chunks as they happen to be loaded would not give the
		// same climate after a reload.
		if (wide && FarBiomes.of(level) != null) {
			far.tick(level, tiles, blockX, blockZ, tick);
			return;
		}

		// Sweep the square the client can have chunks in, carrying on where the last tick stopped.
		int radius = Math.min(Minecraft.getInstance().options.getEffectiveRenderDistance() + 1, 64);
		int side = radius * 2 + 1;
		int area = side * side;
		probes = 0;
		for (int visit = 0; visit < Math.min(VISITS, area) && probes < BUDGET; visit++) {
			cursor = (cursor + 1) % area;
			int chunkX = (blockX >> 4) - radius + cursor % side;
			int chunkZ = (blockZ >> 4) - radius + cursor / side;
			if (tiles.due(chunkX, chunkZ, tick, REPROBE_TICKS)) probe(level, chunkX, chunkZ);
		}
		if (wide) far.tick(level, tiles, blockX, blockZ, tick);
	}

	/** What the worker thread reads. */
	public ClimateSnapshot snapshot() {
		return tiles.snapshot(tick);
	}

	/** False while an empty window is being filled. */
	public boolean ready() {
		return !far.filling();
	}

	/** Chunks asked about in the last tick. */
	public int lastProbes() {
		return probes;
	}

	/** The climate row of a biome: by its id, or for a modded one by what it is like; -1 takes the land around. */
	static int row(Holder<Biome> holder) {
		Integer known = holder.unwrapKey().map(key -> ClimateRows.of(key.identifier().toString())).orElse(null);
		if (known != null) return known;
		Biome biome = holder.value();
		return ClimateRows.nearest(biome.getBaseTemperature(), BiomeDownfall.of(biome), biome.hasPrecipitation(),
				holder.is(BiomeTags.IS_OCEAN), holder.is(BiomeTags.IS_FOREST), holder.is(BiomeTags.IS_MOUNTAIN));
	}

	private void probe(ClientLevel level, int chunkX, int chunkZ) {
		probes++;
		LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
		if (chunk == null || chunk.isEmpty()) return;
		float temperature = 0, downfall = 0, water = 0, height = 0;
		int row = -1;
		for (int column = 0; column < COLUMNS; column++) {
			int x = 4 + 8 * (column & 1), z = 4 + 8 * (column >> 1);
			int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
			if (chunk.getFluidState(pos.set((chunkX << 4) + x, y, (chunkZ << 4) + z)).is(FluidTags.WATER)) water++;
			// The chunk's own biomes: the level's lookup may reach into a neighbouring chunk.
			Holder<Biome> holder = chunk.getBiome(x >> 2, (y + 1) >> 2, z >> 2);
			Biome biome = holder.value();
			if (row < 0) row = row(holder);
			temperature += biome.getBaseTemperature();
			downfall += BiomeDownfall.of(biome);
			height += y + 1;
		}
		tiles.put(chunkX, chunkZ, temperature / COLUMNS, downfall / COLUMNS, water / COLUMNS, height / COLUMNS, row, tick);
	}
}
