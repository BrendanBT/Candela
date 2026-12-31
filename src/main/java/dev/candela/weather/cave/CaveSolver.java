package dev.candela.weather.cave;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds the roofed spaces of a grid and their openings. Each cell keeps at most three of its connected air parts: the
 * largest that sees the sky and the two largest that do not (a house wall often parts a room from the air under its own
 * eaves within one cell), so a wall inside a cell stays closed and both its sides are kept. An opening is made of
 * the block faces between outdoor air and the roofed air behind it. Outdoor air is sky air and the roofed air under eaves,
 * porches and ledges (see {@link #outdoors}); distances are breadth-first from the openings, 4 blocks per cell.
 * Depends only on the grid, not on the order it was filled. No Minecraft.
 */
public final class CaveSolver {
	/** Parts of a cell: 0 sees the sky, the others do not. */
	static final int SLOTS = 3;
	private static final int NODES = SLOTS * CaveGrid.CELLS;
	private static final int MAX_REGIONS = 8, MAX_OPENINGS = 4, SMALL = 8;
	private static final int ACROSS = CaveGrid.SX * 4;

	private static final long X0 = 0x1111111111111111L, X3 = X0 << 3, Z0 = 0x000F000F000F000FL, Z3 = Z0 << 12;
	/** The four blocks of one column of a cell. */
	private static final long COLUMN = 0x0001000100010001L;
	/** Directions: -x +x -y +y -z +z. */
	private static final int[][] DIR = {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};

	/** The level directions: -x +x -z +z. */
	private static final int[] LEVEL = {0, 1, 4, 5};

	private CaveSolver() {
	}

	/** The blocks of a cell, moved one block toward d; what leaves the cell is dropped. */
	private static long step(long p, int d) {
		return switch (d) {
			case 0 -> (p & ~X0) >>> 1;
			case 1 -> (p & ~X3) << 1;
			case 2 -> p >>> 16;
			case 3 -> p << 16;
			case 4 -> (p & ~Z0) >>> 4;
			default -> (p & ~Z3) << 4;
		};
	}

	/** Where the next cell toward d is touched by these blocks, as bits of that cell. */
	private static long across(long p, int d) {
		return switch (d) {
			case 0 -> (p & X0) << 3;
			case 1 -> (p & X3) >>> 3;
			case 2 -> p << 48;
			case 3 -> p >>> 48;
			case 4 -> (p & Z0) << 12;
			default -> (p & Z3) >>> 12;
		};
	}

	/** The cell next to each cell in each direction, -1 outside the grid. */
	private static final int[] NEXT = new int[6 * CaveGrid.CELLS];

	static {
		for (int i = 0; i < NEXT.length; i++) NEXT[i] = beside(i / 6, i % 6);
	}

	private static int neighbour(int cell, int d) {
		return NEXT[6 * cell + d];
	}

	private static int beside(int cell, int d) {
		int x = cell % CaveGrid.SX + DIR[d][0], z = cell / CaveGrid.SX % CaveGrid.SZ + DIR[d][2];
		int y = cell / (CaveGrid.SX * CaveGrid.SZ) + DIR[d][1];
		if (x < 0 || x >= CaveGrid.SX || y < 0 || y >= CaveGrid.SY || z < 0 || z >= CaveGrid.SZ) return -1;
		return CaveGrid.index(x, y, z);
	}

	/**
	 * The air that is outside: sky air; roofed air that sees sky in a straight line along both x and z, with such a block
	 * beside it (where a door and a window merely cross in a room there is none); and air with outside air on two opposite
	 * sides (between a porch's posts). So eaves, porches and overhangs are outdoors, while a room behind a door, a window
	 * or a missing wall sees out one way only (or two opposite ways) and stays inside.
	 */
	private static long[] outdoors(CaveGrid g) {
		long[][] sees = new long[6][];
		for (int d : LEVEL) {
			long[] out = sees[d] = new long[CaveGrid.CELLS];
			// The cell toward d has the lower index for -x and -z: go up then, down otherwise.
			boolean up = d % 2 == 0;
			for (int i = 0; i < CaveGrid.CELLS; i++) {
				int cell = up ? i : CaveGrid.CELLS - 1 - i, next = neighbour(cell, d);
				long air = g.air[cell];
				if (air == 0) continue;
				long e = g.sky[cell] | (next < 0 ? 0 : across(out[next], d ^ 1) & air);
				for (int k = 0; k < 3; k++) e |= step(e, d ^ 1) & air;
				out[cell] = e;
			}
		}
		long[] both = new long[CaveGrid.CELLS], wide = new long[CaveGrid.CELLS], open = new long[CaveGrid.CELLS];
		for (int cell = 0; cell < CaveGrid.CELLS; cell++) {
			both[cell] = (sees[0][cell] | sees[1][cell]) & (sees[4][cell] | sees[5][cell]);
		}
		for (int cell = 0; cell < CaveGrid.CELLS; cell++) {
			if (both[cell] == 0) continue;
			long beside = 0;
			for (int d : LEVEL) beside |= touching(both, cell, d);
			wide[cell] = both[cell] & beside | g.sky[cell];
		}
		for (int cell = 0; cell < CaveGrid.CELLS; cell++) {
			long air = g.air[cell];
			if (air == 0) continue;
			open[cell] = wide[cell] | g.sky[cell]
				| air & (touching(wide, cell, 0) & touching(wide, cell, 1) | touching(wide, cell, 4) & touching(wide, cell, 5));
		}
		return open;
	}

	/** The blocks of a cell whose neighbour toward d is in the mask. */
	private static long touching(long[] mask, int cell, int d) {
		int next = neighbour(cell, d);
		return step(mask[cell], d ^ 1) | (next < 0 ? 0 : across(mask[next], d ^ 1));
	}

	private static void group(CaveGrid g, long[] open, long[] part) {
		for (int cell = 0; cell < CaveGrid.CELLS; cell++) {
			long air = g.air[cell], left = air;
			while (left != 0) {
				long p = left == -1L ? -1L : Long.lowestOneBit(left), before;
				do {
					before = p;
					for (int d = 0; d < 6; d++) p |= step(before, d) & air;
				} while (p != before);
				left &= ~p;
				int size = Long.bitCount(p), node = SLOTS * cell;
				if ((p & open[cell]) != 0) {
					if (size > Long.bitCount(part[node])) part[node] = p;
				} else if (size > Long.bitCount(part[node + 1])) {
					part[node + 2] = part[node + 1];
					part[node + 1] = p;
				} else if (size > Long.bitCount(part[node + 2])) {
					part[node + 2] = p;
				}
			}
		}
	}

	private static int root(int[] parent, int i) {
		while (parent[i] != i) i = parent[i] = parent[parent[i]];
		return i;
	}

	/** The lower index always leads, so the answer does not depend on the order of joins. */
	private static void join(int[] parent, int a, int b) {
		a = root(parent, a);
		b = root(parent, b);
		if (a < b) parent[b] = a;
		else parent[a] = b;
	}

	/** Sums over the sky-to-roofed block faces of one roofed part, or of a whole opening. */
	private static final class Faces {
		int area, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, first;
		double x, y, z, dx, dy, dz;
		boolean inside;
		final List<Integer> nodes = new ArrayList<>(0);

		void add(int cell, long hits, int d) {
			int cx = cell % CaveGrid.SX * 4, cz = cell / CaveGrid.SX % CaveGrid.SZ * 4, cy = cell / (CaveGrid.SX * CaveGrid.SZ) * 4;
			for (; hits != 0; hits &= hits - 1) {
				int b = Long.numberOfTrailingZeros(hits), by = cy + (b >> 4);
				area++;
				x += cx + (b & 3) + 0.5 - 0.5 * DIR[d][0];
				y += by + 0.5 - 0.5 * DIR[d][1];
				z += cz + (b >> 2 & 3) + 0.5 - 0.5 * DIR[d][2];
				dx += DIR[d][0];
				dy += DIR[d][1];
				dz += DIR[d][2];
				minY = Math.min(minY, by);
				maxY = Math.max(maxY, by);
			}
		}

		void add(Faces o) {
			area += o.area;
			x += o.x;
			y += o.y;
			z += o.z;
			dx += o.dx;
			dy += o.dy;
			dz += o.dz;
			minY = Math.min(minY, o.minY);
			maxY = Math.max(maxY, o.maxY);
		}

		CaveOpening opening(CaveGrid g) {
			double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
			double scale = length < 0.25 * area ? 0 : 1 / length;
			return new CaveOpening((float) (g.originX + x / area), (float) (g.originY + y / area), (float) (g.originZ + z / area), area,
				(float) (dx * scale), (float) (dy * scale), (float) (dz * scale), maxY - minY + 1);
		}
	}

	/** Solves a grid that no one else is changing; the player's block position picks the first region. */
	public static CaveResult solve(CaveGrid g, int playerX, int playerY, int playerZ) {
		long[] part = new long[NODES], roofed = new long[NODES];
		long[] open = outdoors(g);
		group(g, open, part);
		for (int n = 0; n < NODES; n++) roofed[n] = n % SLOTS == 0 ? part[n] & ~open[n / SLOTS] : part[n];

		int[] space = new int[NODES];
		Arrays.setAll(space, i -> i);
		boolean[] edge = new boolean[NODES];
		Faces[] faces = new Faces[NODES];
		for (int n = 0; n < NODES; n++) {
			long r = roofed[n];
			if (r == 0) continue;
			int cell = n / SLOTS;
			Faces f = null;
			long own = part[SLOTS * cell] & open[cell];
			for (int d = 0; d < 6; d++) {
				int next = neighbour(cell, d);
				long over = across(r, d);
				if (next < 0 || !g.known[next]) {
					edge[n] |= over != 0;
				} else if (d % 2 == 1) {
					for (int m = SLOTS * next; m < SLOTS * next + SLOTS; m++) {
						if ((over & roofed[m]) != 0) join(space, n, m);
					}
				}
				long hits = n % SLOTS == 0 ? step(own, d) & r : 0;
				if (hits != 0) {
					if (f == null) f = faces[n] = new Faces();
					f.add(cell, hits, d);
					f.inside = true;
				}
				// Outdoor air of the cell on the other side, entering this one toward d.
				int from = neighbour(cell, d ^ 1);
				if (from < 0) continue;
				hits = across(part[SLOTS * from] & open[from], d) & r;
				if (hits != 0) {
					if (f == null) f = faces[n] = new Faces();
					f.add(cell, hits, d);
				}
			}
		}

		// Touching faces of one space make one opening.
		int[] mouth = new int[NODES];
		Arrays.setAll(mouth, i -> i);
		for (int n = 0; n < NODES; n++) {
			if (faces[n] == null) continue;
			int cell = n / SLOTS, cx = cell % CaveGrid.SX, cz = cell / CaveGrid.SX % CaveGrid.SZ, cy = cell / (CaveGrid.SX * CaveGrid.SZ);
			for (int y = Math.max(cy - 1, 0); y <= Math.min(cy + 1, CaveGrid.SY - 1); y++) {
				for (int z = Math.max(cz - 1, 0); z <= Math.min(cz + 1, CaveGrid.SZ - 1); z++) {
					for (int x = Math.max(cx - 1, 0); x <= Math.min(cx + 1, CaveGrid.SX - 1); x++) {
						for (int m = SLOTS * CaveGrid.index(x, y, z), end = m + SLOTS; m < end; m++) {
							if (m < n && faces[m] != null && root(space, m) == root(space, n)) join(mouth, m, n);
						}
					}
				}
			}
		}

		int[] volume = new int[NODES];
		boolean[] continues = new boolean[NODES];
		Faces[] openings = new Faces[NODES];
		List<Integer> roots = new ArrayList<>();
		for (int n = 0; n < NODES; n++) {
			if (roofed[n] == 0) continue;
			int s = root(space, n);
			if (s == n) roots.add(s);
			volume[s] += Long.bitCount(roofed[n]);
			continues[s] |= edge[n];
			if (faces[n] == null) continue;
			int m = root(mouth, n);
			if (openings[m] == null) {
				openings[m] = new Faces();
				openings[m].first = m;
			}
			openings[m].add(faces[n]);
			openings[m].nodes.add(n);
		}
		@SuppressWarnings("unchecked")
		List<Faces>[] found = new List[NODES];
		for (Faces o : openings) {
			if (o == null) continue;
			int s = root(space, o.first);
			if (found[s] == null) found[s] = new ArrayList<>(2);
			found[s].add(o);
		}

		// The flood: from the largest openings of each space. A cell with its own sky air starts at 0.
		short[] distance = new short[NODES];
		byte[] back = new byte[NODES], via = new byte[NODES];
		Arrays.fill(distance, (short) -1);
		Arrays.fill(back, (byte) -1);
		Arrays.fill(via, (byte) -1);
		for (int s : roots) {
			if (found[s] == null) continue;
			found[s].sort((a, b) -> a.area != b.area ? b.area - a.area : a.first - b.first);
			if (found[s].size() > MAX_OPENINGS) found[s].subList(MAX_OPENINGS, found[s].size()).clear();
			for (int i = 0; i < found[s].size(); i++) {
				for (int n : found[s].get(i).nodes) via[n] = (byte) i;
			}
		}
		int[] queue = new int[NODES];
		int tail = 0;
		for (int inside = 1; inside >= 0; inside--) {
			for (int n = 0; n < NODES; n++) {
				if (via[n] < 0 || faces[n].inside != (inside == 1)) continue;
				distance[n] = (short) (inside == 1 ? 0 : CaveGrid.CELL);
				back[n] = (byte) (inside == 1 ? 6 : against(faces[n]));
				queue[tail++] = n;
			}
		}
		for (int head = 0; head < tail; head++) {
			int n = queue[head];
			for (int d = 0; d < 6; d++) {
				int next = neighbour(n / SLOTS, d);
				if (next < 0) continue;
				long over = across(roofed[n], d);
				for (int m = SLOTS * next; m < SLOTS * next + SLOTS; m++) {
					if ((over & roofed[m]) == 0 || distance[m] >= 0) continue;
					distance[m] = (short) (distance[n] + CaveGrid.CELL);
					back[m] = (byte) (d ^ 1);
					via[m] = via[n];
					queue[tail++] = m;
				}
			}
		}

		// Up to 8 regions: the player's first, then the largest; slivers are left out.
		int here = -1;
		int cell = CaveResult.cellAt(g.originX, g.originY, g.originZ, playerX, playerY, playerZ);
		if (cell >= 0) {
			long b = 1L << CaveGrid.bit(playerX - g.originX, playerY - g.originY, playerZ - g.originZ);
			for (int m = SLOTS * cell; m < SLOTS * cell + SLOTS; m++) {
				if ((roofed[m] & b) != 0) here = root(space, m);
			}
		}
		int player = here;
		roots.sort((a, b) -> a == player ? -1 : b == player ? 1 : volume[a] != volume[b] ? volume[b] - volume[a] : a - b);
		// Every space has its own air; only the first few, without slivers, are listed.
		int listed = 0;
		while (listed < Math.min(roots.size(), MAX_REGIONS) && (volume[roots.get(listed)] >= SMALL || roots.get(listed) == player)) listed++;

		int[] slotOf = new int[NODES];
		Arrays.fill(slotOf, -1);
		for (int i = 0; i < roots.size(); i++) slotOf[roots.get(i)] = i;
		double[][] sum = new double[roots.size()][MAX_OPENINGS];
		int[][] count = new int[roots.size()][MAX_OPENINGS];
		short[] region = new short[NODES];
		Arrays.fill(region, (short) -1);
		for (int n = 0; n < NODES; n++) {
			if (roofed[n] == 0) continue;
			int i = slotOf[root(space, n)];
			region[n] = (short) i;
			if (i >= 0 && via[n] >= 0) {
				sum[i][via[n]] += distance[n];
				count[i][via[n]]++;
			}
		}
		byte[][] clear = new byte[listed][ACROSS * CaveGrid.SZ * 4];
		columns(roofed, region, clear);
		List<CaveRegion> regions = new ArrayList<>(roots.size());
		for (int i = 0; i < roots.size(); i++) {
			int s = roots.get(i);
			List<CaveOpening> list = new ArrayList<>();
			double share = 0;
			for (int k = 0; found[s] != null && k < found[s].size(); k++) {
				Faces o = found[s].get(k);
				list.add(o.opening(g));
				share += CaveResult.openness(o.area, sum[i][k] / Math.max(count[i][k], 1));
			}
			int floor = 0, tall = 0;
			for (byte h : i < listed ? clear[i] : new byte[0]) {
				if (h != 0) floor++;
				tall = Math.max(tall, h);
			}
			regions.add(new CaveRegion(volume[s], floor, tall, continues[s], (float) Math.min(share, 1), List.copyOf(list)));
		}
		return new CaveResult(g.originX, g.originY, g.originZ, roofed, region, distance, back, via, clear, List.copyOf(regions), listed);
	}

	/** Per block column and region, the longest unbroken run of roofed air. */
	private static void columns(long[] roofed, short[] region, byte[][] clear) {
		int layer = CaveGrid.SX * CaveGrid.SZ;
		for (int column = 0; column < layer; column++) {
			for (int c = 0; c < 16; c++) {
				int at = column % CaveGrid.SX * 4 + (c & 3) + ACROSS * (column / CaveGrid.SX * 4 + (c >> 2));
				int in = -1, run = 0;
				for (int cy = 0; cy < CaveGrid.SY; cy++) {
					int node = SLOTS * (column + layer * cy);
					long any = 0, own = 0;
					for (int slot = 0; slot < SLOTS; slot++) {
						long bits = region[node + slot] < 0 || region[node + slot] >= clear.length ? 0 : (roofed[node + slot] >>> c) & COLUMN;
						any |= bits;
						if (in >= 0 && region[node + slot] == in) own |= bits;
					}
					// Most cells are empty here or all one region's air.
					if (any == 0 && in < 0) continue;
					if (own == COLUMN) {
						run += 4;
						continue;
					}
					for (int y = 0; y < 64; y += 16) {
						int r = -1;
						for (int slot = 0; slot < SLOTS; slot++) {
							if (region[node + slot] >= 0 && region[node + slot] < clear.length && (roofed[node + slot] >>> (c + y) & 1) != 0) r = region[node + slot];
						}
						if (r != in) {
							longest(clear, in, at, run);
							in = r;
							run = 0;
						}
						run++;
					}
				}
				longest(clear, in, at, run);
			}
		}
	}

	private static void longest(byte[][] clear, int region, int column, int run) {
		if (region >= 0 && run > clear[region][column]) clear[region][column] = (byte) run;
	}

	/** The direction back to the sky: against the way most faces point. */
	private static int against(Faces f) {
		double ax = Math.abs(f.dx), ay = Math.abs(f.dy), az = Math.abs(f.dz);
		if (ay >= ax && ay >= az) return f.dy > 0 ? 2 : 3;
		return ax >= az ? f.dx > 0 ? 0 : 1 : f.dz > 0 ? 4 : 5;
	}
}
