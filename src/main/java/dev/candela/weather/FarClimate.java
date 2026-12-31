package dev.candela.weather;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import dev.candela.Candela;
import dev.candela.distant.FarStore;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/**
 * The climate of land the client's chunks do not tell, on its own thread. In the game's own world all of it comes from
 * the generator; elsewhere unloaded chunks come from the distant store, with biomes from the nearest known land. Client
 * main thread only.
 */
final class FarClimate {
	private static final ExecutorService READER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela far climate");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});
	/** Window positions looked at and chunks asked for in a tick, and the age at which a far sample is read again. */
	private static final int VISITS = 1024, BATCH = 256, REPROBE_TICKS = 6000;
	private static final int VALUES = 5;
	/** Temperature lost per block above {@link #LAPSE_FROM}. */
	private static final float LAPSE = 0.00125F;
	private static final float LAPSE_FROM = 80;

	private final int[] chunkX = new int[BATCH], chunkZ = new int[BATCH];
	private @Nullable CompletableFuture<float[]> pending;
	private int count, cursor;

	/** Tiles asked of the generator at once after the window was filled. */
	private static final int TILES = 64;
	/** Whether the whole window is being filled: no climate to go by yet. */
	private boolean filling;

	boolean filling() {
		return filling;
	}

	void clear() {
		filling = false;
		pending = null;
		cursor = 0;
	}

	void tick(ClientLevel level, ClimateTiles tiles, int blockX, int blockZ, int tick) {
		FarBiomes world = FarBiomes.of(level);
		if (world != null) {
			generated(world, tiles, tick);
			return;
		}
		if (pending != null) {
			if (!pending.isDone()) return;
			float[] found = pending.exceptionally(e -> {
				Candela.LOGGER.debug("Far climate was not read", e);
				return null;
			}).join();
			pending = null;
			for (int i = 0; found != null && i < count; i++) {
				int at = i * VALUES;
				if (Float.isNaN(found[at])) continue;
				tiles.putFar(chunkX[i], chunkZ[i], found[at], found[at + 1], found[at + 2], found[at + 3], (int) found[at + 4], tick);
			}
		}
		int side = tiles.side * (ClimateTiles.TILE / 16);
		count = 0;
		for (int visit = 0; visit < VISITS && count < BATCH; visit++) {
			cursor = (cursor + 1) % (side * side);
			int x = (blockX >> 4) - side / 2 + cursor % side;
			int z = (blockZ >> 4) - side / 2 + cursor / side;
			if (!tiles.wantsFar(x, z, tick, REPROBE_TICKS)
					|| level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) != null) continue;
			chunkX[count] = x;
			chunkZ[count++] = z;
		}
		if (count == 0) return;
		float[] near = tiles.nearest(chunkX[0], chunkZ[0]);
		if (near == null) return;
		FarStore store = FarStore.of(level.dimension());
		int[] xs = Arrays.copyOf(chunkX, count), zs = Arrays.copyOf(chunkZ, count);
		pending = CompletableFuture.supplyAsync(() -> read(store, near, xs, zs), READER);
	}

	/** Temperature, downfall, water, height and climate row of each chunk, NaN first where the store does not know it. */
	private static float[] read(FarStore store, float[] near, int[] xs, int[] zs) {
		float[] out = new float[xs.length * VALUES];
		float[] surface = new float[2];
		for (int i = 0; i < xs.length; i++) {
			float temperature = 0, downfall = 0, water = 0, height = 0;
			boolean known = true;
			int row = -1;
			for (int column = 0; column < 4 && known; column++) {
				int x = (xs[i] << 4) + 4 + 8 * (column & 1), z = (zs[i] << 4) + 4 + 8 * (column >> 1);
				known = store.surface(x, z, surface);
				if (!known) break;
				height += surface[0];
				water += surface[1];
				temperature += near[0] - LAPSE * Math.max(0, surface[0] - LAPSE_FROM);
				downfall += near[1];
			}
			int at = i * VALUES;
			out[at] = known ? temperature / 4 : Float.NaN;
			out[at + 1] = downfall / 4;
			out[at + 2] = water / 4;
			out[at + 3] = height / 4;
			out[at + 4] = row;
		}
		return out;
	}

	/**
	 * In the game's own world the land is what the generator says, a tile at a time and the same in every session. An
	 * empty window is asked whole.
	 */
	private void generated(FarBiomes world, ClimateTiles tiles, int tick) {
		int each = ClimateTiles.TILE / 16;
		if (pending != null) {
			if (!pending.isDone()) return;
			float[] found = pending.exceptionally(e -> {
				Candela.LOGGER.warn("The generator's climate was not read", e);
				return null;
			}).join();
			pending = null;
			for (int i = 0; found != null && i < found.length; i += 7) {
				for (int chunk = 0; chunk < each * each; chunk++) {
					tiles.putFar((int) found[i] + chunk % each, (int) found[i + 1] + chunk / each, found[i + 2], found[i + 3],
							found[i + 4], found[i + 5], (int) found[i + 6], tick);
				}
			}
			if (filling) tiles.filled(tick);
			filling = false;
		}
		boolean whole = tiles.empty();
		int most = whole ? tiles.side * tiles.side : TILES;
		int[] wanted = new int[2 * most];
		int asked = 0;
		for (int visit = 0; visit < tiles.side * tiles.side && asked < most; visit++) {
			cursor = (cursor + 1) % (tiles.side * tiles.side);
			int x = (tiles.originX() + cursor % tiles.side) * each, z = (tiles.originZ() + cursor / tiles.side) * each;
			if (!tiles.wantsFar(x, z, tick, Integer.MAX_VALUE)) continue;
			wanted[2 * asked] = x;
			wanted[2 * asked++ + 1] = z;
		}
		if (asked == 0) return;
		filling = whole;
		int[] chunks = Arrays.copyOf(wanted, 2 * asked);
		pending = CompletableFuture.supplyAsync(() -> generate(world, chunks), READER);
	}

	/** The chunk of each tile's corner, then temperature, downfall, water, height and climate row at its middle. */
	private static float[] generate(FarBiomes world, int[] chunks) {
		float[] out = new float[chunks.length / 2 * 7];
		for (int i = 0; i < chunks.length / 2; i++) {
			int x = (chunks[2 * i] << 4) + ClimateTiles.TILE / 2, z = (chunks[2 * i + 1] << 4) + ClimateTiles.TILE / 2;
			int surface = world.height(x, z, Heightmap.Types.WORLD_SURFACE_WG);
			boolean water = world.height(x, z, Heightmap.Types.OCEAN_FLOOR_WG) < surface;
			Holder<Biome> holder = world.at(x, surface, z);
			int at = 7 * i;
			out[at] = chunks[2 * i];
			out[at + 1] = chunks[2 * i + 1];
			out[at + 2] = holder.value().getBaseTemperature();
			out[at + 3] = BiomeDownfall.of(holder.value());
			out[at + 4] = water ? 1 : 0;
			out[at + 5] = surface;
			out[at + 6] = ClimateProbe.row(holder);
		}
		return out;
	}
}
