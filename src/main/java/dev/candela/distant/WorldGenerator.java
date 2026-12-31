package dev.candela.distant;

import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.mixin.ChunkMapAccessor;
import dev.candela.mixin.MinecraftServerAccessor;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * Generates land in singleplayer worlds with the game's own generator, so it is real terrain that is saved with the
 * world. A new world gets a few minutes at full speed before the player enters. After that a trickle continues around
 * the player whenever the server has time to spare. Runs on the server thread.
 */
public final class WorldGenerator {
	private static final int CORES = Runtime.getRuntime().availableProcessors();
	/** Keeps every core busy without holding too many half-finished chunks in memory. */
	private static final int NEW_WORLD_PENDING = Math.clamp(CORES * 6, 16, 160);
	/** Chunks per band, see offsets. */
	private static final int BAND = 8;
	private static final long UNLOAD_INTERVAL_NANOS = 50_000_000L;
	private static final int MAX_LEAVING = 768;
	private static final int UNLOADS_PER_ROUND = 3000;
	private static final long SCAN_BUDGET_NANOS = 350_000L;

	private static TicketType ticket;

	/** What the loading screen shows. Written by the server thread, read by the client. */
	public static final class Progress {
		public final FarStore store;
		public final ChunkPos center;
		public final int radius;
		public final int total;
		public final long start = Util.getNanos();
		public final long deadline;
		public volatile int done;
		/** How far out the band being worked on reaches, in chunks. */
		public volatile int finishedRadius;
		public volatile boolean stop;

		private Progress(FarStore store, ChunkPos center, int radius, int total, long nanos) {
			this.store = store;
			this.center = center;
			this.radius = radius;
			this.total = total;
			this.deadline = this.start + nanos;
		}
	}

	private record Request(int x, int z, CompletableFuture<?> future) {
	}

	private static volatile @Nullable Progress progress;

	private static final List<Request> BACKGROUND = new ArrayList<>();
	private static final LongOpenHashSet IN_FLIGHT = new LongOpenHashSet();
	private static @Nullable ServerLevel backgroundLevel;
	private static long[] ring = new long[0];
	private static int ringRadius;
	private static int frontNext;
	private static int backNext;
	private static float lastLookX;
	private static float lastLookZ = 1.0F;
	private static boolean skippedUnloaded;
	private static int ringX;
	private static int ringZ;
	private static int waitTicks;
	private static int backgroundDone;

	private WorldGenerator() {
	}

	public static void register() {
		// Loads chunks without ticking them, and is never written to the save.
		ticket = Registry.register(BuiltInRegistries.TICKET_TYPE, Candela.id("distant_terrain"), new TicketType(TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING));
	}

	/** Null unless a new world is being generated right now. */
	public static @Nullable Progress progress() {
		return progress;
	}

	public static int backgroundDone() {
		return backgroundDone;
	}

	/** Called when a world has loaded its spawn area but nobody has joined yet. */
	public static void newWorld(IntegratedServer server) {
		ServerLevel level = server.overworld();
		int radius = Settings.distantChunks();
		if (level.getGameTime() > 0L || Settings.newWorldSeconds <= 0 || radius == 0 || !FarTerrain.supported(level)) {
			return;
		}
		ChunkPos center = ChunkPos.containing(level.getRespawnData().pos());
		long[] offsets = offsets(radius);
		Progress current = new Progress(FarStore.of(level.dimension()), center, radius, offsets.length, Settings.newWorldSeconds * 1_000_000_000L);
		progress = current;
		List<Request> pending = new ArrayList<>();
		try {
			generate(server, level, current, offsets, pending);
		} catch (RuntimeException e) {
			// The world itself is fine without the extra land.
			Candela.LOGGER.error("Stopped generating distant land early", e);
		} finally {
			for (Request request : pending) {
				release(level, request);
			}
			progress = null;
		}
		Candela.LOGGER.info("Generated {} chunks around spawn in {} s", current.done, (Util.getNanos() - current.start) / 1_000_000_000L);
	}

	private static void generate(IntegratedServer server, ServerLevel level, Progress current, long[] offsets, List<Request> pending) {
		MinecraftServerAccessor access = (MinecraftServerAccessor) server;
		ServerChunkCache chunks = level.getChunkSource();
		ChunkMapAccessor storage = (ChunkMapAccessor) chunks.chunkMap;
		AtomicInteger writes = storage.candela$activeWrites();
		boolean draining = false;
		int next = 0;
		long lastUnload = 0L;
		int rounds = 0;
		while (!current.stop && server.isRunning() && Minecraft.getInstance().isRunning() && Util.getNanos() < current.deadline) {
			for (Iterator<Request> requests = pending.iterator(); requests.hasNext(); ) {
				Request request = requests.next();
				if (request.future.isDone()) {
					finish(level, current.store, request);
					requests.remove();
					current.done++;
				}
			}
			// The game lets go of finished chunks at its lowest priority, so while there is always more to generate it never
			// happens, and memory fills up. Fast processors also outrun the disk. Pause until both have caught up.
			int leaving = storage.candela$pendingUnloads().size();
			int limit = memoryTight() ? MAX_LEAVING / 8 : MAX_LEAVING;
			draining = leaving + writes.get() > (draining ? limit / 4 : limit);
			while (!draining && pending.size() < NEW_WORLD_PENDING && next < offsets.length) {
				pending.add(request(level, current.center.x() + ChunkPos.getX(offsets[next]), current.center.z() + ChunkPos.getZ(offsets[next])));
				next++;
			}
			if (pending.isEmpty() && next == offsets.length) {
				return;
			}
			long oldest = offsets[Math.min(next - pending.size(), offsets.length - 1)];
			current.finishedRadius = (band(oldest) + 1) * BAND;

			// Wait the way the game does while it prepares spawn: the server thread keeps working on chunk tasks.
			access.candela$setNextTickTime(Util.getNanos() + 5_000_000L);
			access.candela$waitUntilNextTick();
			if (Util.getNanos() - lastUnload > UNLOAD_INTERVAL_NANOS) {
				lastUnload = Util.getNanos();
				// Saves and unloads finished chunks, so memory use stays flat. The limit counts chunks, not time: given
				// time, the game keeps looking for more to save until it runs out, and generation starves meanwhile.
				int[] left = {UNLOADS_PER_ROUND};
				chunks.tick(() -> left[0]-- > 0, false);
				if (++rounds % 100 == 0) {
					Candela.LOGGER.debug("Generating: {} done, {} pending, {} loaded, {} writes, {} leaving", current.done, pending.size(), chunks.getLoadedChunksCount(), writes.get(), leaving);
				}
			}
		}
	}

	private static boolean memoryTight() {
		Runtime runtime = Runtime.getRuntime();
		return runtime.totalMemory() - runtime.freeMemory() > runtime.maxMemory() * 7L / 10L;
	}

	/** Called after every server tick. */
	public static void tick(IntegratedServer server) {
		if (backgroundLevel != null) {
			ServerLevel level = backgroundLevel;
			FarStore store = FarStore.of(level.dimension());
			BACKGROUND.removeIf(request -> {
				if (!request.future.isDone()) {
					return false;
				}
				finish(level, store, request);
				backgroundDone++;
				return true;
			});
		}
		if (server.getPlayerList().getPlayers().isEmpty()) {
			return;
		}
		ServerPlayer player = server.getPlayerList().getPlayers().getFirst();
		ServerLevel level = player.level();
		int radius = Settings.distantChunks();
		if (radius == 0 || !FarTerrain.supported(level)) {
			return;
		}
		SavedUpgrade.tick(level, FarStore.of(level.dimension()), player.chunkPosition(), radius);
		if (!Settings.backgroundGeneration) {
			return;
		}
		if (level != backgroundLevel) {
			if (!BACKGROUND.isEmpty()) {
				return;
			}
			backgroundLevel = level;
			ring = new long[0];
			ringRadius = 0;
			frontNext = 0;
			backNext = 0;
			skippedUnloaded = false;
			IN_FLIGHT.clear();
		}
		if (--waitTicks > 0) {
			return;
		}
		ServerChunkCache chunks = level.getChunkSource();
		ChunkMapAccessor storage = (ChunkMapAccessor) chunks.chunkMap;
		long avgTick = server.getAverageTickTimeNanos();
		int pendingTasks = chunks.getPendingTasksCount();
		int activeWrites = storage.candela$activeWrites().get();
		int pendingUnloads = storage.candela$pendingUnloads().size();
		Runtime runtime = Runtime.getRuntime();
		long usedMem = runtime.totalMemory() - runtime.freeMemory();
		long maxMem = runtime.maxMemory();
		int maxInFlight;
		int dispatchBudget;
		if (usedMem > maxMem * 88L / 100L || avgTick > 20_000_000L || pendingTasks > 160 || activeWrites > 48 || pendingUnloads > 2048) {
			return;
		} else if (usedMem > maxMem * 7L / 10L || avgTick > 14_000_000L || pendingTasks > 80 || activeWrites > 24 || pendingUnloads > 1024) {
			maxInFlight = Math.clamp(CORES / 4, 1, 3);
			dispatchBudget = 1;
			waitTicks = 2;
		} else if (avgTick > 8_000_000L || activeWrites > 12) {
			maxInFlight = Math.clamp(CORES, 2, 10);
			dispatchBudget = Math.clamp(CORES / 4, 1, 3);
		} else {
			maxInFlight = Math.clamp(CORES * 2, 4, 24);
			dispatchBudget = Math.clamp(CORES / 2, 2, 6);
		}
		if (BACKGROUND.size() >= maxInFlight) {
			return;
		}

		float yaw = player.getYRot() * Mth.DEG_TO_RAD;
		float lookX = -Mth.sin(yaw);
		float lookZ = Mth.cos(yaw);
		int x = player.chunkPosition().x();
		int z = player.chunkPosition().z();
		if (radius != ringRadius || Math.max(Math.abs(x - ringX), Math.abs(z - ringZ)) > 4) {
			if (radius != ringRadius) {
				ring = offsets(radius);
				ringRadius = radius;
			}
			ringX = x;
			ringZ = z;
			frontNext = 0;
			backNext = 0;
			skippedUnloaded = false;
			lastLookX = lookX;
			lastLookZ = lookZ;
		} else if (lookX * lastLookX + lookZ * lastLookZ < 0.82F) {
			frontNext = 0;
			lastLookX = lookX;
			lastLookZ = lookZ;
		}

		FarStore store = FarStore.of(level.dimension());
		long deadline = System.nanoTime() + SCAN_BUDGET_NANOS;
		int checks = 0;
		while (dispatchBudget > 0 && BACKGROUND.size() < maxInFlight && checks < 16384 && System.nanoTime() < deadline) {
			boolean forward = frontNext < ring.length;
			if (!forward && backNext >= ring.length) {
				if (skippedUnloaded) {
					frontNext = 0;
					backNext = 0;
					skippedUnloaded = false;
				}
				break;
			}
			int cursor = forward ? frontNext++ : backNext++;
			checks++;
			long offset = ring[cursor];
			int dx = ChunkPos.getX(offset);
			int dz = ChunkPos.getZ(offset);
			boolean inFront = dx * dx + dz * dz <= 256 || dx * lookX + dz * lookZ >= -0.15F * Math.hypot(dx, dz);
			if (forward != inFront) {
				continue;
			}
			int chunkX = ringX + dx;
			int chunkZ = ringZ + dz;
			FarRegion region = store.region(chunkX >> 4, chunkZ >> 4);
			if (region.isFull()) {
				continue;
			}
			if (!region.loaded) {
				skippedUnloaded = true;
				continue;
			}
			long packed = ChunkPos.pack(chunkX, chunkZ);
			if (!region.hasChunk(chunkX, chunkZ) && !SavedUpgrade.absent(packed) && chunks.getChunkNow(chunkX, chunkZ) == null) {
				// Its saved copy, if there is one, is read first without loading it into the world.
				skippedUnloaded = true;
			} else if (!region.hasChunk(chunkX, chunkZ) && !IN_FLIGHT.contains(packed)) {
				LevelChunk loaded = chunks.getChunkNow(chunkX, chunkZ);
				if (loaded != null) {
					ChunkSummary.store(loaded, store);
					backgroundDone++;
				} else {
					IN_FLIGHT.add(packed);
					BACKGROUND.add(request(level, chunkX, chunkZ));
					dispatchBudget--;
				}
			}
		}
	}

	/** Saved chunks of the world read into the distant store since it was opened. */
	public static int upgraded() {
		return SavedUpgrade.done();
	}

	/** Whether every saved chunk in reach has been read. */
	public static boolean upgradeFinished() {
		return SavedUpgrade.finished();
	}

	/** Call when the world closes. */
	public static void reset() {
		SavedUpgrade.reset();
		BACKGROUND.clear();
		IN_FLIGHT.clear();
		backgroundLevel = null;
		ring = new long[0];
		ringRadius = 0;
		frontNext = 0;
		backNext = 0;
		skippedUnloaded = false;
	}

	private static Request request(ServerLevel level, int x, int z) {
		return new Request(x, z, level.getChunkSource().addTicketAndLoadWithRadius(ticket, new ChunkPos(x, z), 0));
	}

	private static void finish(ServerLevel level, FarStore store, Request request) {
		IN_FLIGHT.remove(ChunkPos.pack(request.x, request.z));
		LevelChunk chunk = level.getChunkSource().getChunkNow(request.x, request.z);
		if (chunk != null) {
			ChunkSummary.store(chunk, store);
		}
		release(level, request);
	}

	private static void release(ServerLevel level, Request request) {
		level.getChunkSource().removeTicketWithRadius(ticket, new ChunkPos(request.x, request.z), 0);
	}

	/**
	 * Every chunk offset within the radius, grouped into 4x4 micro-tiles in concentric bands and snake-ordered within each
	 * micro-tile so neighbouring chunk generations share hot proto-chunk neighbourhoods.
	 */
	private static long[] offsets(int radius) {
		List<Long> offsets = new ArrayList<>();
		for (int z = -radius; z <= radius; z++) {
			for (int x = -radius; x <= radius; x++) {
				if (square(x) + square(z) <= square(radius)) {
					offsets.add(ChunkPos.pack(x, z));
				}
			}
		}
		offsets.sort(Comparator
			.<Long>comparingInt(WorldGenerator::microBand)
			.thenComparingDouble(WorldGenerator::microAngle)
			.thenComparingInt(WorldGenerator::microSnake));
		return offsets.stream().mapToLong(Long::longValue).toArray();
	}

	private static int microBand(long offset) {
		int mx = (ChunkPos.getX(offset) >> 2) * 4 + 2;
		int mz = (ChunkPos.getZ(offset) >> 2) * 4 + 2;
		return (int) Math.sqrt(square(mx) + square(mz)) / BAND;
	}

	private static double microAngle(long offset) {
		int mx = (ChunkPos.getX(offset) >> 2) * 4 + 2;
		int mz = (ChunkPos.getZ(offset) >> 2) * 4 + 2;
		return Math.atan2(mz, mx);
	}

	private static int microSnake(long offset) {
		int lx = ChunkPos.getX(offset) & 3;
		int lz = ChunkPos.getZ(offset) & 3;
		return (lz << 2) | ((lz & 1) == 0 ? lx : 3 - lx);
	}

	private static int band(long offset) {
		return (int) Math.sqrt(square(ChunkPos.getX(offset)) + square(ChunkPos.getZ(offset))) / BAND;
	}

	private static int square(int value) {
		return value * value;
	}
}
