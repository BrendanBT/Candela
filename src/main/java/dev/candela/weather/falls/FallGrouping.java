package dev.candela.weather.falls;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** From section masks to falls: vertical runs of three blocks or more, joined where neighbours share height and foot. */
public final class FallGrouping {
	private static final int LEAST = 3;
	private static final int FOOT_APART = 2;

	private static final class Run {
		final int x, z;
		int lo, hi;
		boolean water, rock;
		int parent;

		Run(int x, int z) {
			this.x = x;
			this.z = z;
		}
	}

	private FallGrouping() {
	}

	public static List<Fall> group(Collection<FallMask> masks) {
		// Every falling block as y with its two foot bits, gathered by column.
		Map<Long, List<Integer>> columns = new HashMap<>();
		for (FallMask m : masks) {
			for (int word = 0; word < 64; word++) {
				for (long bits = m.falling[word]; bits != 0L; bits &= bits - 1) {
					int i = word << 6 | Long.numberOfTrailingZeros(bits);
					int x = m.x * 16 + (i & 15), y = m.y * 16 + (i >> 8), z = m.z * 16 + (i >> 4 & 15);
					int packed = y << 2 | (FallMask.get(m.onWater, i) ? 1 : 0) | (FallMask.get(m.onRock, i) ? 2 : 0);
					columns.computeIfAbsent(key(x, z), k -> new ArrayList<>()).add(packed);
				}
			}
		}
		List<Run> runs = new ArrayList<>();
		Map<Long, List<Integer>> at = new HashMap<>();
		for (var column : columns.entrySet()) {
			List<Integer> cells = column.getValue();
			cells.sort(null);
			int x = (int) (column.getKey() >> 32), z = column.getKey().intValue();
			Run run = null;
			for (int i = 0; i < cells.size(); i++) {
				int cell = cells.get(i), y = cell >> 2;
				if (run == null || y != run.hi + 1) {
					keep(runs, at, run);
					run = new Run(x, z);
					run.lo = y;
					run.water = (cell & 1) != 0;
					run.rock = (cell & 2) != 0;
				}
				run.hi = y;
			}
			keep(runs, at, run);
		}
		for (int i = 0; i < runs.size(); i++) {
			Run a = runs.get(i);
			for (long neighbour : new long[] {key(a.x + 1, a.z), key(a.x, a.z + 1)}) {
				for (int j : at.getOrDefault(neighbour, List.of())) {
					Run b = runs.get(j);
					if (a.lo <= b.hi && b.lo <= a.hi && Math.abs(a.lo - b.lo) <= FOOT_APART) runs.get(root(runs, i)).parent = root(runs, j);
				}
			}
		}
		Map<Integer, int[]> boxes = new HashMap<>();
		for (int i = 0; i < runs.size(); i++) {
			Run r = runs.get(i);
			// minX, maxX, minZ, maxZ, columns, foot, top, on water, on rock
			int[] b = boxes.computeIfAbsent(root(runs, i), k -> new int[] {r.x, r.x, r.z, r.z, 0, r.lo, r.hi + 1, 0, 0});
			b[0] = Math.min(b[0], r.x);
			b[1] = Math.max(b[1], r.x);
			b[2] = Math.min(b[2], r.z);
			b[3] = Math.max(b[3], r.z);
			b[4]++;
			b[5] = Math.min(b[5], r.lo);
			b[6] = Math.max(b[6], r.hi + 1);
			b[7] += r.water ? 1 : 0;
			b[8] += r.rock ? 1 : 0;
		}
		List<Fall> falls = new ArrayList<>();
		for (int[] b : boxes.values()) {
			Fall.Splash splash = b[7] == 0 && b[8] == 0 ? Fall.Splash.NONE : b[7] >= b[8] ? Fall.Splash.WATER : Fall.Splash.ROCK;
			falls.add(new Fall(b[0], b[1], b[2], b[3], b[4], b[5], b[6], splash));
		}
		return falls;
	}

	private static void keep(List<Run> runs, Map<Long, List<Integer>> at, Run run) {
		if (run == null || run.hi - run.lo + 1 < LEAST) return;
		run.parent = runs.size();
		at.computeIfAbsent(key(run.x, run.z), k -> new ArrayList<>()).add(runs.size());
		runs.add(run);
	}

	private static int root(List<Run> runs, int i) {
		while (runs.get(i).parent != i) {
			runs.get(i).parent = runs.get(runs.get(i).parent).parent;
			i = runs.get(i).parent;
		}
		return i;
	}

	private static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}
}
