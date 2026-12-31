package dev.candela.weather.cave;

import dev.candela.Candela;
import java.lang.ref.WeakReference;
import java.util.BitSet;
import java.util.Locale;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Keeps the grid round the player read and solved. Off unless {@link #debug} (-Dcandela.caves=true): nothing uses it
 * yet. A tick on the client thread does one thing: moves the grid, copies it for the worker, or reads cells, each
 * stopping once {@link #BUDGET} is used and going on the next tick. One solve runs at a time on a worker, at most two a second.
 */
public final class CaveWatch {
	public static boolean debug = Boolean.getBoolean("candela.caves");
	private static final long BUDGET = 250_000;
	private static final int STEP = 16, EVERY = 10, AGAIN = 128;

	/** {@code spare} is the copy the worker solves; it is written only while no solve runs. */
	private static CaveGrid grid, spare;
	private static final CaveTimes clock = new CaveTimes();
	private static CaveReader reader;
	private static volatile Buffers prepared;
	private static boolean preparing, moving;
	/** The next row of the copy being made, -1 when none is. */
	private static int copying = -1;
	private static BlockPos at = BlockPos.ZERO;
	private static final BitSet edited = new BitSet();
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static int cursor, sinceSolve, ticks, generation;
	private static boolean filled, changed, busy;
	private static Vec3 last = Vec3.ZERO;
	private static volatile Solved done;
	private static CaveResult result;
	private static CaveModel model;
	private static CaveAirJob air = new CaveAirJob();
	private static long readNanos, maxReadNanos, solveNanos, maxSolveNanos;

	private record Solved(int generation, CaveResult result, CaveModel model, long nanos) {
	}

	private CaveWatch() {
	}

	public static void tick(@Nullable ClientLevel level, @Nullable Vec3 eye) {
		if (!debug || level == null || eye == null) {
			if (grid != null || preparing) clear();
			return;
		}
		long cpu = CaveTimes.cpu();
		long start = System.nanoTime();
		if (grid == null || !world.refersTo(level)) {
			if (grid != null || world.get() != null) clear();
			prepare(level, eye);
		} else {
			work(level, eye, start);
		}
		air.tick(level, eye, model);
		readNanos = System.nanoTime() - start;
		maxReadNanos = Math.max(maxReadNanos, readNanos);
		clock.add(readNanos, CaveTimes.cpu() - cpu);
		if (++ticks % 100 == 0) log();
	}

	/** The buffers are made on a worker: together they would cost a tick several milliseconds. */
	private static void prepare(ClientLevel level, Vec3 eye) {
		Buffers made = prepared;
		if (made != null) {
			prepared = null;
			preparing = false;
			world = new WeakReference<>(level);
			grid = made.grid;
			spare = made.spare;
			reader = made.reader;
			// Nothing is read yet, so there is nothing to move.
			grid.originX = corner(eye.x, CaveGrid.SX);
			grid.originY = corner(eye.y, CaveGrid.SY);
			grid.originZ = corner(eye.z, CaveGrid.SZ);
		} else if (!preparing) {
			preparing = true;
			Util.backgroundExecutor().execute(new Prepare());
		}
	}

	private record Buffers(CaveGrid grid, CaveGrid spare, CaveReader reader) {
	}

	private record Prepare() implements Runnable {
		@Override
		public void run() {
			prepared = new Buffers(new CaveGrid(), new CaveGrid(), new CaveReader());
		}
	}

	/** One of: move on, copy on, or read, each until the budget is used. */
	private static void work(ClientLevel level, Vec3 eye, long start) {
		long deadline = start + BUDGET;
		Solved solved = done;
		if (solved != null) {
			done = null;
			busy = false;
			if (solved.generation == generation && solved.result != null) {
				result = solved.result;
				model = solved.model;
				solveNanos = solved.nanos;
				maxSolveNanos = Math.max(maxSolveNanos, solveNanos);
			}
		}
		// Flying fast: what is read now is left behind before it is used.
		boolean fast = eye.distanceToSqr(last) > 1.5 * 1.5;
		last = eye;
		sinceSolve++;
		if (moving) {
			moving = !grid.stepMove(deadline);
			return;
		}
		if (copying >= 0) {
			copy(deadline);
			return;
		}
		int x = corner(eye.x, CaveGrid.SX), y = corner(eye.y, CaveGrid.SY), z = corner(eye.z, CaveGrid.SZ);
		if (x != grid.originX || y != grid.originY || z != grid.originZ) {
			// An edit not yet read would be lost in the move: unread, the first pass takes it.
			for (int c = edited.nextSetBit(0); c >= 0; c = edited.nextSetBit(c + 1)) grid.forget(c);
			edited.clear();
			grid.startMove(x, y, z);
			moving = !grid.stepMove(deadline);
			cursor = 0;
			filled = false;
			changed = true;
		} else if (sinceSolve >= EVERY && changed && !busy && !fast) {
			changed = false;
			busy = true;
			sinceSolve = 0;
			copying = 0;
			at = BlockPos.containing(eye);
			copy(deadline);
		} else {
			read(level, start);
		}
	}

	/** Copies the grid on; once whole it goes to the worker. Nothing is read meanwhile. */
	private static void copy(long deadline) {
		copying = grid.copyRows(spare, copying, deadline);
		if (copying < 0) Util.backgroundExecutor().execute(new Solve(generation, spare, reader.biomes, at.getX(), at.getY(), at.getZ()));
	}

	private static int corner(double at, int cells) {
		return Math.floorDiv((int) Math.floor(at) - cells * CaveGrid.CELL / 2 + STEP / 2, STEP) * STEP;
	}

	private static void read(ClientLevel level, long start) {
		for (int c = edited.nextSetBit(0); c >= 0; c = edited.nextSetBit(c + 1)) {
			edited.clear(c);
			changed |= reader.read(level, grid, c);
			if (System.nanoTime() - start > BUDGET) return;
		}
		int again = 0;
		for (int i = 0; i < CaveGrid.CELLS && again < AGAIN && System.nanoTime() - start <= BUDGET; i++) {
			int cell = CaveReader.ORDER[cursor];
			// The first pass takes the unread cells; after it, all are looked at again in turn.
			if (filled || !grid.known(cell)) {
				changed |= reader.read(level, grid, cell);
				if (filled) again++;
			}
			if (++cursor == CaveGrid.CELLS) {
				cursor = 0;
				filled = true;
			}
		}
	}

	/** A record, not a lambda, whose first linking would cost the client thread a millisecond. */
	private record Solve(int job, CaveGrid copy, BiomeTable biomes, int x, int y, int z) implements Runnable {
		@Override
		public void run() {
			CaveResult solved = null;
			CaveModel made = null;
			long start = System.nanoTime();
			try {
				solved = CaveSolver.solve(copy, x, y, z);
				made = new CaveModel(copy, solved, biomes.table());
			} catch (RuntimeException e) {
				Candela.LOGGER.warn("Cave solve failed", e);
			} finally {
				done = new Solved(job, solved, made, System.nanoTime() - start);
			}
		}
	}

	/** A block changed: its cell is read again, and those below, whose sky it may have shut off or opened. */
	public static void blockChanged(BlockPos pos) {
		if (grid == null) return;
		int cx = Math.floorDiv(pos.getX() - grid.originX, 4), cz = Math.floorDiv(pos.getZ() - grid.originZ, 4);
		if (cx < 0 || cx >= CaveGrid.SX || cz < 0 || cz >= CaveGrid.SZ) return;
		for (int cy = Math.min(Math.floorDiv(pos.getY() - grid.originY, 4), CaveGrid.SY - 1); cy >= 0; cy--) {
			edited.set(CaveGrid.index(cx, cy, cz));
		}
	}

	private static void clear() {
		grid = spare = null;
		moving = false;
		copying = -1;
		result = null;
		model = null;
		air = new CaveAirJob();
		done = null;
		busy = false;
		edited.clear();
		world = new WeakReference<>(null);
		cursor = sinceSolve = 0;
		filled = changed = false;
		generation++;
	}

	/** Null until the first solve. */
	public static @Nullable CaveResult result() {
		return result;
	}

	/** The air of the roofed spaces; null until the first step. */
	public static @Nullable CaveState state() {
		return air.state();
	}

	/** The air at any place, inside or out; false before the first state. */
	public static boolean air(double x, double y, double z, AirAt out) {
		CaveState state = air.state();
		if (state != null) state.air(x, y, z, out);
		return state != null;
	}

	/** Holds the weather outside at these numbers, or null for the weather model. For tests. */
	public static void outside(@Nullable Outside outside) {
		CaveAirJob.fixed = outside;
	}

	/** Whether every loaded cell has been read and solved. */
	public static boolean settled() {
		return filled && !moving && !changed && !busy && edited.isEmpty();
	}

	/** Last and largest times since the last reset, in milliseconds. */
	public static String times() {
		return String.format(Locale.ROOT, "read %.3f ms (max %.3f), solve %.2f ms (max %.2f)",
			readNanos / 1e6, maxReadNanos / 1e6, solveNanos / 1e6, maxSolveNanos / 1e6);
	}

	/** Wall clock per client tick: the 99.9th percentile and the worst. */
	public static String tickStats() {
		return clock.percentiles();
	}

	/** Mean client thread time per tick on both clocks. */
	public static String meanTimes() {
		return clock.means();
	}

	public static void resetTimes() {
		maxReadNanos = maxSolveNanos = 0;
	}

	private static void log() {
		if (result == null) return;
		Candela.LOGGER.info("Caves: {}, filled {}, {}", times(), filled, result.regions());
	}
}
