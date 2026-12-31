package dev.candela.distant;

import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.SpanMerge;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ExecutionException;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** The regions of one dimension, in memory and on disk. All file access happens on one background thread. */
public final class FarStore {
	/** Most spans of a 2x2 cell. */
	private static final int CELL_CAP = 8;
	private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela distant terrain files");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});
	private static final Map<ResourceKey<Level>, FarStore> OPEN = new ConcurrentHashMap<>();
	private static volatile @Nullable Path root;

	private final Map<Long, FarRegion> regions = new ConcurrentHashMap<>();
	/** Where files are written, and where files of older formats are read from. Both null without files. */
	private final @Nullable Path folder;
	private final @Nullable Path old;

	private FarStore(@Nullable Path folder, @Nullable Path old) {
		this.folder = folder;
		this.old = old;
	}

	/** Starts a world. A null folder keeps everything in memory only. */
	public static void open(@Nullable Path folder) {
		OPEN.clear();
		root = folder;
	}

	/** Saves everything and forgets the world. */
	public static void close() {
		saveAll();
		OPEN.clear();
		try {
			// The game may delete or move the world folder next, so nothing may still be writing to it.
			IO.submit(() -> { }).get(20, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (ExecutionException | TimeoutException e) {
			Candela.LOGGER.warn("Distant terrain was still saving", e);
		}
		root = null;
	}

	public static void saveAll() {
		OPEN.values().forEach(FarStore::save);
	}

	public static FarStore of(ResourceKey<Level> dimension) {
		return OPEN.computeIfAbsent(dimension, key -> {
			Path folder = root;
			if (folder == null) {
				return new FarStore(null, null);
			}
			String name = key.identifier().toString().replaceAll("[^a-z0-9._-]", "_");
			return new FarStore(folder.resolveSibling("distant2").resolve(name), folder.resolve(name));
		});
	}

	public Collection<FarRegion> regions() {
		return this.regions.values();
	}

	/** Never null, but may still be empty while its file is being read. */
	public FarRegion region(int x, int z) {
		return this.regions.computeIfAbsent(ChunkPos.pack(x, z), key -> {
			FarRegion region = new FarRegion(x, z);
			if (this.folder == null) {
				region.loaded = true;
			} else {
				IO.execute(() -> this.load(region));
			}
			return region;
		});
	}

	/**
	 * Writes the height of the ground or water surface at a column, to 4 blocks, and 1 for water or 0 for land. False
	 * where nothing is held. Reads only what is in memory; any thread.
	 */
	public boolean surface(int blockX, int blockZ, float[] out) {
		int x = blockX >> 2, z = blockZ >> 2;
		FarRegion region = this.existing(x >> 6, z >> 6);
		if (region == null) {
			return false;
		}
		short raw = FarRegion.height(region.cell(1, x & 63, z & 63));
		if (raw == FarRegion.NO_HEIGHT) {
			return false;
		}
		// Water lies an eighth under its block's top, which marks it.
		boolean water = (raw & FarRegion.HEIGHT_SCALE - 1) == FarRegion.HEIGHT_SCALE - 1;
		out[0] = (raw + (water ? 1 : 0)) / (float) FarRegion.HEIGHT_SCALE;
		out[1] = water ? 1 : 0;
		return true;
	}

	public @Nullable FarRegion existing(int x, int z) {
		return this.regions.get(ChunkPos.pack(x, z));
	}

	/** Records a chunk as seen now, from its single-block columns. */
	public void put(int chunkX, int chunkZ, ChunkData single) {
		int x = chunkX >> 4;
		int z = chunkZ >> 4;
		FarRegion region = this.region(x, z);
		ChunkData pairs = new SpanMerge().halve(single, CELL_CAP);
		if (!region.put(FarRegion.index(chunkX, chunkZ), Settings.fineDistant() ? single : null, pairs)) {
			return;
		}
		// Walls along a region's edge depend on the columns next door.
		if ((chunkX & 15) == 0) {
			this.touch(x - 1, z);
		} else if ((chunkX & 15) == 15) {
			this.touch(x + 1, z);
		}
		if ((chunkZ & 15) == 0) {
			this.touch(x, z - 1);
		} else if ((chunkZ & 15) == 15) {
			this.touch(x, z + 1);
		}
	}

	private void touch(int x, int z) {
		FarRegion region = this.existing(x, z);
		if (region != null) {
			region.touch();
		}
	}

	/** Drops saved regions further away than this from the given region. */
	void evict(int centerX, int centerZ, int radius) {
		this.regions.values().removeIf(region -> region.loaded && !region.unsaved
			&& Math.max(Math.abs(region.x - centerX), Math.abs(region.z - centerZ)) > radius);
	}

	/** Keeps single-block data in memory only for regions up to this far from the given one. */
	void keepFine(int centerX, int centerZ, int radius) {
		for (FarRegion region : this.regions.values()) {
			int distance = Math.max(Math.abs(region.x - centerX), Math.abs(region.z - centerZ));
			if (distance > radius + 1) {
				region.dropFine();
			} else if (distance <= radius && region.loaded && !region.fineLoaded && !region.fineRequested) {
				region.fineRequested = true;
				IO.execute(() -> this.loadFine(region));
			}
		}
	}

	private void save() {
		if (this.folder == null) {
			return;
		}
		for (FarRegion region : this.regions.values()) {
			if (region.unsaved && region.loaded) {
				IO.execute(() -> this.write(region));
			}
		}
	}

	private void load(FarRegion region) {
		try {
			this.read(region, false);
		} finally {
			region.loaded = true;
		}
		// Neighbours may have been meshed without walls along this edge. Only bumps versions, so it cannot cause more loads.
		this.touch(region.x - 1, region.z);
		this.touch(region.x + 1, region.z);
		this.touch(region.x, region.z - 1);
		this.touch(region.x, region.z + 1);
	}

	private void loadFine(FarRegion region) {
		try {
			this.read(region, true);
		} finally {
			region.fineLoaded = true;
		}
	}

	/** The new file first; the old one, which is only ever read, fills what that does not have. */
	private void read(FarRegion region, boolean single) {
		String name = region.x + "." + region.z;
		try {
			SpanFile.read(this.folder.resolve(name + ".far2"), region, single);
		} catch (IOException | RuntimeException e) {
			// Only a cache: the land is summarised again when it is next seen.
			Candela.LOGGER.warn("Ignoring unreadable distant terrain file {}: {}", name, e.toString());
		}
		try {
			LegacyFar.read(this.old.resolve(name + ".far"), region, single);
		} catch (IOException | RuntimeException e) {
			Candela.LOGGER.warn("Ignoring unreadable old distant terrain file {}: {}", name, e.toString());
		}
	}

	private void write(FarRegion region) {
		if (!region.unsaved) {
			return;
		}
		if (!region.fineLoaded) {
			// Otherwise blocks that are only in the file would be lost.
			this.loadFine(region);
		}
		region.writing = true;
		region.unsaved = false;
		Path file = this.folder.resolve(region.x + "." + region.z + ".far2");
		try {
			SpanFile.write(file, region);
		} catch (IOException e) {
			region.unsaved = true;
			Candela.LOGGER.warn("Could not save distant terrain to {}", file, e);
		} finally {
			region.writing = false;
		}
	}
}
