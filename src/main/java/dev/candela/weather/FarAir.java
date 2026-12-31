package dev.candela.weather;

import dev.candela.Candela;
import dev.candela.weather.model.ClimateRows;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The climate far round in cells of 512 blocks, as the integrated server's generator has it, whatever chunks are loaded.
 * A worker of its own fills them further out than anything looks; everybody else only reads, the client and the rain grid
 * the same numbers. A cell that is filled late, after a join or a teleport, counts for nothing and then fades in.
 */
public final class FarAir {
	private static final int CELL = 512;
	/**
	 * Cells kept along each axis; how far round the player anything looks (8000 upwind from the far edge of the weather's
	 * own window); and how far they are filled, at least 2000 blocks further.
	 */
	private static final int SIDE = 96;
	private static final int NEEDED = 25;
	private static final int REACH = 30;
	private static final int BATCH = 128;
	private static final double FADE_TICKS = 1000;

	private static final long[] KEYS = new long[SIDE * SIDE];
	private static final long[] BORN = new long[SIDE * SIDE];
	private static final int[] ROW = new int[SIDE * SIDE];
	private static final float[] HEIGHT = new float[SIDE * SIDE];
	private static final boolean[] WATER = new boolean[SIDE * SIDE];
	/** The cells round the player, nearest first, as pairs of offsets. */
	private static final int[] ORDER = order();
	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Candela far air");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});
	private static Object level;
	private static Lookup world;
	private static boolean ready;
	private static long now;
	private static boolean busy;
	private static long spent;
	private static int looked;
	private static boolean told;

	/** What a cell holds, asked at its middle: climate row, height and 1 for water. */
	public interface Lookup {
		void look(int x, int z, int[] out);
	}

	static {
		Arrays.fill(KEYS, Long.MIN_VALUE);
	}

	private FarAir() {
	}

	/** The world to ask, null for none: then there is no far air. Server thread. */
	public static synchronized void world(ServerLevel served) {
		if (served == level) return;
		if (served == null) {
			source(null, null);
			return;
		}
		FarBiomes biomes = FarBiomes.of(served);
		source(served, (x, z, out) -> {
			int surface = biomes.height(x, z, Heightmap.Types.WORLD_SURFACE_WG);
			out[1] = surface;
			out[2] = biomes.height(x, z, Heightmap.Types.OCEAN_FLOOR_WG) < surface ? 1 : 0;
			int row = ClimateProbe.row(biomes.at(x, surface, z));
			out[0] = row < 0 ? ClimateRows.PLAINS : row;
		});
	}

	/** Where the cells come from, known by {@code of}; the checks have their own. */
	public static synchronized void source(Object of, Lookup lookup) {
		level = of;
		world = lookup;
		Arrays.fill(KEYS, Long.MIN_VALUE);
		busy = told = ready = false;
		spent = 0;
		looked = 0;
	}

	/** Whether everything anything looks at round the player is there; until then the last weather holds. */
	public static synchronized boolean ready() {
		return world == null || ready;
	}

	/** Whether the worker has nothing in hand. */
	public static synchronized boolean idle() {
		return !busy;
	}

	/** Has the worker fill what is missing round a place, at one game time. Server thread, every tick. */
	public static synchronized void around(double x, double z, long time) {
		now = time;
		if (world == null) return;
		int column = Math.floorDiv((int) Math.floor(x), CELL), row = Math.floorDiv((int) Math.floor(z), CELL);
		int[] wanted = new int[2 * BATCH];
		int count = 0, nearest = REACH + 1;
		for (int i = 0; i < ORDER.length && count < BATCH; i += 2) {
			int c = column + ORDER[i], r = row + ORDER[i + 1];
			if (KEYS[slot(c, r)] == key(c, r)) continue;
			nearest = Math.min(nearest, Math.max(Math.abs(ORDER[i]), Math.abs(ORDER[i + 1])));
			wanted[2 * count] = c;
			wanted[2 * count++ + 1] = r;
		}
		ready = nearest > NEEDED;
		if (busy) return;
		if (count == 0) {
			if (!told && looked > 0) {
				told = true;
				Candela.LOGGER.info("Far air: {} cells looked up in {} ms on thread Candela far air, {} us each", looked,
						spent / 1_000_000, spent / 1000 / looked);
			}
			return;
		}
		busy = true;
		Lookup asked = world;
		int most = count;
		WORKER.execute(() -> fill(asked, wanted, most, column, row));
	}

	private static void fill(Lookup asked, int[] wanted, int count, int middle, int centre) {
		int[] found = new int[3];
		try {
			for (int i = 0; i < count; i++) {
				int column = wanted[2 * i], row = wanted[2 * i + 1];
				long from = System.nanoTime();
				asked.look(column * CELL + CELL / 2, row * CELL + CELL / 2, found);
				synchronized (FarAir.class) {
					if (asked != world) return;
					int at = slot(column, row);
					KEYS[at] = key(column, row);
					// Beyond anything that looks, nothing can see it arrive: it counts in full.
					boolean unseen = Math.max(Math.abs(column - middle), Math.abs(row - centre)) > NEEDED;
					BORN[at] = unseen ? now - (long) FADE_TICKS : now;
					ROW[at] = found[0];
					HEIGHT[at] = found[1];
					WATER[at] = found[2] > 0;
					spent += System.nanoTime() - from;
					looked++;
				}
			}
		} catch (RuntimeException e) {
			Candela.LOGGER.warn("The generator's climate was not read", e);
		} finally {
			synchronized (FarAir.class) {
				if (asked == world) busy = false;
			}
		}
	}

	public static synchronized boolean present() {
		return world != null;
	}

	/** 0..1 how much of what lies round a place is filled and faded in. */
	public static synchronized double known(double x, double z) {
		double u = x / CELL - 0.5, v = z / CELL - 0.5;
		int column = (int) Math.floor(u), row = (int) Math.floor(v);
		double sum = 0;
		for (int corner = 0; corner < 4; corner++) sum += weight(column, row, u - column, v - row, corner);
		return sum;
	}

	/** Fills the climate here from the cells round it that are known; false where none is. */
	public static synchronized boolean climate(double x, double z, float[] out) {
		double u = x / CELL - 0.5, v = z / CELL - 0.5;
		int column = (int) Math.floor(u), row = (int) Math.floor(v);
		double sum = 0;
		for (int corner = 0; corner < 4; corner++) sum += weight(column, row, u - column, v - row, corner);
		if (sum <= 1.0e-9) return false;
		Arrays.fill(out, 0);
		for (int corner = 0; corner < 4; corner++) {
			float share = (float) (weight(column, row, u - column, v - row, corner) / sum);
			if (share <= 0) continue;
			ClimateRows.add(ROW[slot(column + (corner & 1), row + (corner >> 1))], share, out);
		}
		return true;
	}

	/** The height or the share of water here, with {@code near} standing in for what is not known. */
	public static synchronized double height(double x, double z, double near) {
		return between(x, z, near, false);
	}

	public static synchronized double water(double x, double z, double near) {
		return between(x, z, near, true);
	}

	private static double between(double x, double z, double near, boolean water) {
		double u = x / CELL - 0.5, v = z / CELL - 0.5;
		int column = (int) Math.floor(u), row = (int) Math.floor(v);
		double sum = near;
		for (int corner = 0; corner < 4; corner++) {
			double share = weight(column, row, u - column, v - row, corner);
			if (share <= 0) continue;
			int at = slot(column + (corner & 1), row + (corner >> 1));
			sum += share * ((water ? WATER[at] ? 1 : 0 : HEIGHT[at]) - near);
		}
		return sum;
	}

	private static double weight(int column, int row, double fx, double fz, int corner) {
		int c = column + (corner & 1), r = row + (corner >> 1);
		int at = slot(c, r);
		if (KEYS[at] != key(c, r)) return 0;
		double in = Math.clamp((now - BORN[at]) / FADE_TICKS, 0, 1);
		return in * ((corner & 1) == 0 ? 1 - fx : fx) * (corner < 2 ? 1 - fz : fz);
	}

	private static int slot(int column, int row) {
		return Math.floorMod(row, SIDE) * SIDE + Math.floorMod(column, SIDE);
	}

	private static long key(int column, int row) {
		return (long) column << 32 | row & 0xFFFFFFFFL;
	}

	private static int[] order() {
		int[] out = new int[2 * (2 * REACH + 1) * (2 * REACH + 1)];
		int at = 0;
		for (int ring = 0; ring <= REACH; ring++) {
			for (int r = -ring; r <= ring; r++) {
				for (int c = -ring; c <= ring; c++) {
					if (Math.max(Math.abs(c), Math.abs(r)) != ring) continue;
					out[at++] = c;
					out[at++] = r;
				}
			}
		}
		return out;
	}
}
