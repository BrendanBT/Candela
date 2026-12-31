package dev.candela.distant;

import dev.candela.Candela;
import dev.candela.distant.span.ChunkData;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/** Brings the world's saved chunks into the distant store, nearest first. Server thread. */
final class SavedUpgrade {
	private static final int IN_FLIGHT = 48;
	private static final int PUTS_PER_TICK = 24;
	private static final int CHECKS_PER_TICK = 4096;

	private record Request(int x, int z, CompletableFuture<@Nullable ChunkData> future) {
	}

	private static final ArrayDeque<Request> PENDING = new ArrayDeque<>();
	/** Chunks the world has no finished copy of, which may be generated. */
	private static final LongOpenHashSet ABSENT = new LongOpenHashSet();
	private static @Nullable ServerLevel level;
	private static long[] ring = new long[0];
	private static int centerX;
	private static int centerZ;
	private static int radius;
	private static int next;
	private static boolean waiting;
	private static int done;

	private SavedUpgrade() {
	}

	static boolean absent(long chunk) {
		return ABSENT.contains(chunk);
	}

	static void tick(ServerLevel current, FarStore store, ChunkPos player, int wanted) {
		if (current != level) {
			reset();
			level = current;
		}
		if (wanted != radius || Math.max(Math.abs(player.x() - centerX), Math.abs(player.z() - centerZ)) > 8) {
			if (wanted != radius) {
				ring = offsets(wanted);
			}
			radius = wanted;
			centerX = player.x();
			centerZ = player.z();
			next = 0;
		}
		collect(store);
		for (int checks = 0; next < ring.length && checks < CHECKS_PER_TICK && PENDING.size() < IN_FLIGHT; checks++) {
			int x = centerX + ChunkPos.getX(ring[next]);
			int z = centerZ + ChunkPos.getZ(ring[next]);
			FarRegion region = store.region(x >> 4, z >> 4);
			if (!region.loaded) {
				waiting = true;
				next++;
				continue;
			}
			next++;
			if (!region.isReal(x, z) && !ABSENT.contains(ChunkPos.pack(x, z))) {
				PENDING.add(new Request(x, z, SavedChunkReader.read(current, new ChunkPos(x, z))));
			}
		}
		if (next == ring.length && waiting) {
			waiting = false;
			next = 0;
		}
	}

	private static void collect(FarStore store) {
		int puts = 0;
		while (!PENDING.isEmpty() && PENDING.peek().future.isDone() && puts < PUTS_PER_TICK) {
			Request request = PENDING.poll();
			ChunkData data = null;
			try {
				data = request.future.join();
			} catch (RuntimeException e) {
				// Left alone: it is summarised when it is next seen.
				Candela.LOGGER.warn("Could not read saved chunk {} {}", request.x, request.z, e);
				continue;
			}
			if (data == null) {
				ABSENT.add(ChunkPos.pack(request.x, request.z));
			} else if (!store.region(request.x >> 4, request.z >> 4).isReal(request.x, request.z)) {
				store.put(request.x, request.z, data);
				puts++;
				done++;
			}
		}
	}

	/** Saved chunks taken into the store since the world was opened. */
	static int done() {
		return done;
	}

	static boolean finished() {
		return radius > 0 && next >= ring.length && PENDING.isEmpty() && !waiting;
	}

	static void reset() {
		PENDING.clear();
		ABSENT.clear();
		level = null;
		radius = 0;
		next = 0;
		done = 0;
	}

	private static long[] offsets(int radius) {
		long[] found = new long[(2 * radius + 1) * (2 * radius + 1)];
		int count = 0;
		for (int z = -radius; z <= radius; z++) {
			for (int x = -radius; x <= radius; x++) {
				if (x * x + z * z <= radius * radius) {
					// Sorted by distance, which sits above the place.
					found[count++] = (long) (x * x + z * z) << 32 | (x + 1024) << 16 | z + 1024;
				}
			}
		}
		Arrays.sort(found, 0, count);
		long[] offsets = new long[count];
		for (int i = 0; i < count; i++) {
			offsets[i] = ChunkPos.pack((int) (found[i] >> 16 & 0xFFFF) - 1024, (int) (found[i] & 0xFFFF) - 1024);
		}
		return offsets;
	}
}
