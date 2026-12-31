package dev.candela.weather.cloud;

import dev.candela.weather.SkyWind;
import dev.candela.weather.WeatherNoise;
import dev.candela.weather.model.Kind;
import dev.candela.weather.span.Heaps;
import dev.candela.weather.span.SpanMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * One group's clouds as blocks: cells of 12 blocks in the group's drifting frame, steps of 4 blocks as bits. The span maps
 * say only how much of the sky around a place is covered, by which kind and how high; the shapes are {@link Heaps}' or {@link CloudShape}'s,
 * drawn on one level base. Between two keyframes each changed block switches at its own moment. A block that changed keeps its new state
 * for at least a minute. The cover, kinds and height follow the map over minutes, so clouds mostly drift. One per group, used by the cloud worker only.
 */
public final class SpanBlocks {
	static final int WORDS = 3, BITS = WORDS * 64;
	/** World height of bit 0. */
	static final int BOTTOM_Y = -64;
	/** Keyframes after which the older half of the changed blocks is free again. */
	private static final int HOLD = 12;
	/** Latest moment of a change, so that its fade ends with the keyframe. */
	private static final double LATEST = 0.68, FADE = 0.3;
	/** Ticks over which the clouds follow the map: calm, and where it rains or a storm grows. */
	private static final double CALM = 5000, QUICK = 800;
	/** The shapes' own time runs this much slower than the game's. */
	private static final double PACE = 0.3;
	/** Cells each way over which the map's cover is averaged: about 120 blocks across. */
	private static final int BLUR = 5;
	/** The kinds a map's cloud is drawn as. */
	private static final CloudKind[] KINDS = {CloudKind.STRATUS, CloudKind.STRATOCUMULUS, CloudKind.CUMULUS, CloudKind.CONGESTUS,
		CloudKind.CUMULONIMBUS, CloudKind.ALTOCUMULUS, CloudKind.ALTOSTRATUS, CloudKind.CIRRUS, CloudKind.CIRROSTRATUS};
	/** Per map cell: cover, top, rain, base, the share of each kind, then the amount of the heaps. */
	private static final int COVER = 0, TOP = 1, RAIN = 2, BASE = 3, KIND = 4, HEAP = KIND + 9, FIELDS = HEAP + 1;
	/** A heap thinner than this many blocks is fair weather cumulus, whatever the column calls it. */
	private static final float TOWERING = 110;

	private final SpanGroup group;
	private final long seed;
	private final Heaps heaps = new Heaps();
	/** The mean base of the map's clouds as a step, or -1 with none about. */
	private float height;
	/** The step the group's flat base lies at, kept while the clouds' own height stays near it. */
	private int deck = -1;
	/** The window: {@code side} cells square from (originX, originZ) in the drifting frame. */
	int side, originX, originZ;
	/** Blocks before and after, and those changed in this and the last span of {@link #HOLD} keyframes. */
	long[] before, after;
	private long[] fresh, older;
	byte[] style;
	/** Per cell: what it was drawn from, for the checks. */
	private byte[] parts;
	private short[] low, high;
	private long time = Long.MIN_VALUE;
	private int keys;

	private float[][] fields;
	/** Per cell of the window: the fields as the clouds have them, following the map's. */
	private float[] slow;
	/** Per cell: the kind it is drawn as, which another must clearly outweigh to take over. */
	private byte[] kinds;
	/** The mean base the deck is sliding to, in steps, and the keyframes since it last moved one. */
	private float level = -1;
	private int held;

	public SpanBlocks(SpanGroup group, long seed) {
		this.group = group;
		this.seed = seed;
	}

	/**
	 * Takes the next keyframe. Cell (i, j) of the window lies at {@code (originX + i) * 12 + share * offset} in the world.
	 */
	public void next(SpanMap map, SkyWind wind, int radius) {
		long now = map.time();
		if (now == time && side == radius * 2) return;
		double driftX = group.drift(wind, now, true), driftZ = group.drift(wind, now, false);
		int newSide = radius * 2;
		int newX = (int) Math.floor(((map.originX() + map.side() / 2) * 12.0 - driftX) / 12) - radius;
		int newZ = (int) Math.floor(((map.originZ() + map.side() / 2) * 12.0 - driftZ) / 12) - radius;
		// After a jump in time or place the map is taken as it is.
		boolean restart = side != newSide || now < time || now - time > 1200 || Math.abs(newX - originX) > newSide / 4
			|| Math.abs(newZ - originZ) > newSide / 4;
		double passed = restart ? 0 : now - time;
		float calm = (float) (1 - Math.exp(-passed / CALM)), quick = (float) (1 - Math.exp(-passed / QUICK));
		float[] wasSlow = slow;
		slow = new float[newSide * newSide * FIELDS];
		byte[] wasKinds = kinds;
		kinds = new byte[newSide * newSide];
		long[] was = after, wasFresh = fresh, wasOlder = older;
		int oldX = originX, oldZ = originZ, oldSide = side;
		int cells = newSide * newSide;
		before = new long[cells * WORDS];
		after = new long[cells * WORDS];
		fresh = new long[cells * WORDS];
		older = new long[cells * WORDS];
		style = new byte[cells * 3];
		parts = new byte[cells];
		low = new short[cells];
		high = new short[cells];
		side = newSide;
		originX = newX;
		originZ = newZ;
		time = now;
		if (++keys % HOLD == 0) {
			wasOlder = wasFresh;
			wasFresh = null;
		}
		blur(map);
		int slid = 0;
		if (restart || deck < 0) {
			level = height;
			deck = height < 0 ? -1 : Math.round(height);
			restart = true;
		} else if (height >= 0) {
			level += (height - level) * calm;
			// A step at a time, a minute apart at least: the blocks' states move up or down with it.
			if (++held > HOLD && Math.abs(level - deck) > 0.75F) {
				slid = level > deck ? 1 : -1;
				deck += slid;
				held = 0;
			}
		}
		CloudQuality quality = radius > 96 ? CloudQuality.EXTREME : CloudQuality.HIGH;
		long[] target = new long[WORDS];
		int shiftX = Heaps.shift(driftX), shiftZ = Heaps.shift(driftZ);
		for (int j = 0; j < side; j++) {
			for (int i = 0; i < side; i++) {
				int cell = j * side + i, x = i + originX - oldX, z = j + originZ - oldZ;
				boolean known = !restart && x >= 0 && z >= 0 && x < oldSide && z < oldSide;
				int old = known ? (z * oldSide + x) * WORDS : -1;
				follow(cell, i, j, driftX, driftZ, map, known ? wasSlow : null, known ? old / WORDS * FIELDS : -1, calm, quick);
				kinds[cell] = known ? wasKinds[old / WORDS] : -1;
				shape(cell, i, j, map, shiftX, shiftZ, quality, target);
				for (int w = 0; w < WORDS; w++) {
					int at = cell * WORDS + w;
					if (!known) {
						before[at] = after[at] = target[w];
						continue;
					}
					long a = slid(was, old, w, slid);
					long f = wasFresh == null ? 0 : slid(wasFresh, old, w, slid), o = wasOlder == null ? 0 : slid(wasOlder, old, w, slid);
					long b = a & (f | o) | target[w] & ~(f | o);
					before[at] = a;
					after[at] = b;
					fresh[at] = f | a ^ b;
					older[at] = o;
				}
			}
		}
		fields = null;
	}

	/** The map's cover, top, rain, base and kinds, each averaged over the cells around. Fog is not drawn. */
	private void blur(SpanMap map) {
		int n = map.side();
		fields = new float[FIELDS][n * n];
		double bases = 0;
		int clouded = 0;
		for (int at = 0; at < n * n; at++) {
			if (group != SpanGroup.HIGH) fields[HEAP][at] = map.heap(at, group == SpanGroup.LOW);
			float most = 0, densest = 0;
			int lowest = 0;
			for (int span = 0; span < map.count(at); span++) {
				int k = map.kind(at, span);
				if (k == Kind.FOG || SpanGroup.of(k) != group || map.density(at, span) <= 0.2F) continue;
				if (map.density(at, span) > densest) {
					densest = map.density(at, span);
					lowest = map.base(at, span);
				}
				// Stratocumulus and altocumulus are drawn from the heaps' amount alone.
				if (k == Kind.STRATOCUMULUS || k == Kind.ALTOCUMULUS || map.density(at, span) <= most) continue;
				most = map.density(at, span);
				int drawn = switch (k) {
					case Kind.CUMULUS_HUMILIS, Kind.CUMULUS_MEDIOCRIS -> 2;
					case Kind.CUMULUS_CONGESTUS -> map.top(at, span) - map.base(at, span) > TOWERING ? 3 : 2;
					case Kind.CUMULONIMBUS -> 4;
					case Kind.ALTOSTRATUS -> 6;
					case Kind.CIRRUS -> 7;
					case Kind.CIRROSTRATUS -> 8;
					default -> 0;
				};
				for (int other = KIND; other < HEAP; other++) fields[other][at] = 0;
				fields[KIND + drawn][at] = 1;
				fields[COVER][at] = 1;
				fields[TOP][at] = map.top(at, span);
				fields[BASE][at] = map.base(at, span);
				fields[RAIN][at] = map.rain(at);
			}
			if (densest > 0) {
				bases += lowest;
				clouded++;
			}
		}
		height = clouded == 0 ? -1 : (float) ((bases / clouded - BOTTOM_Y) / 4);
		float[] line = new float[n];
		for (float[] field : fields) {
			// Along the rows, then along the columns.
			for (int pass = 0; pass < 2; pass++) {
				int step = pass == 0 ? 1 : n, next = pass == 0 ? n : 1;
				for (int row = 0; row < n; row++) {
					for (int i = 0; i < n; i++) line[i] = field[row * next + i * step];
					for (int i = 0; i < n; i++) {
						float sum = 0;
						for (int d = -BLUR; d <= BLUR; d++) sum += line[Math.clamp(i + d, 0, n - 1)];
						field[row * next + i * step] = sum / (2 * BLUR + 1);
					}
				}
			}
		}
	}

	private static long slid(long[] words, int from, int w, int by) {
		long own = words[from + w];
		if (by > 0) return own << 1 | (w > 0 ? words[from + w - 1] >>> 63 : 0);
		if (by < 0) return own >>> 1 | (w < WORDS - 1 ? words[from + w + 1] << 63 : 0);
		return own;
	}

	/** Moves a cell's cover, kinds and height towards the map's: slowly, but quickly where it rains or a storm grows. */
	private void follow(int cell, int i, int j, double driftX, double driftZ, SpanMap map, float[] was, int old, float calm,
			float quick) {
		int n = map.side();
		double fx = Math.clamp(((originX + i + 0.5) * 12 + driftX) / 12 - map.originX() - 0.5, 0, n - 1.001);
		double fz = Math.clamp(((originZ + j + 0.5) * 12 + driftZ) / 12 - map.originZ() - 0.5, 0, n - 1.001);
		int x = (int) fx, z = (int) fz, at = z * n + x;
		float u = (float) (fx - x), v = (float) (fz - z);
		float share = read(RAIN, at, n, u, v) > 0.005F || read(KIND + 4, at, n, u, v) > 0.05F ? quick : calm;
		for (int field = 0; field < FIELDS; field++) {
			float now = read(field, at, n, u, v);
			slow[cell * FIELDS + field] = was == null ? now : was[old + field] + (now - was[old + field]) * share;
		}
	}

	/** The blocks a cell should hold. */
	private void shape(int cell, int i, int j, SpanMap map, int shiftX, int shiftZ, CloudQuality quality, long[] out) {
		long now = map.time();
		Arrays.fill(out, 0);
		low[cell] = high[cell] = 0;
		double a = (originX + i + 0.5) * 12, b = (originZ + j + 0.5) * 12;
		int own = cell * FIELDS;
		float cover = slow[own + COVER], amount = slow[own + HEAP];
		if (deck < 0 || cover < 0.02F && amount < 0.002F) return;
		long bits = 0;
		float rain = 0;
		int opacity = 0;
		if (cover >= 0.02F) {
			int main = kinds[cell];
			float most = main < 0 ? -1 : slow[own + KIND + main] + 0.15F * cover;
			for (int k = 0; k < KINDS.length; k++) {
				float share = slow[own + KIND + k];
				if (share > most) {
					most = share;
					main = k;
				}
			}
			kinds[cell] = (byte) main;
			CloudKind kind = KINDS[main];
			rain = slow[own + RAIN] / cover;
			// A sheet that rains is closed.
			bits = CloudShape.column(kind, quality, seed + kind.layer().salt(), a, b, now * PACE,
					rain > 0.05F && cover > 0.8F ? 1.05F : cover);
			// Not taller than the map's own cloud.
			float thick = (slow[own + TOP] - slow[own + BASE]) / cover;
			int most4 = Math.clamp(Math.round(thick / 4), group == SpanGroup.LOW ? 3 : 1, 63 - CloudPattern.FLOOR);
			bits &= (1L << CloudPattern.FLOOR + most4) - 1;
			if (bits != 0) {
				opacity = main == 6 ? 6 : kind.body().opacity();
				// Cumulus, congestus and cumulonimbus, else an even sheet.
				parts[cell] = (byte) (main >= 2 && main <= 4 ? 2 : 4);
			}
		}
		long heaped = 0;
		if (amount >= 0.002F) {
			boolean lower = group == SpanGroup.LOW;
			// The map has worked out the same cell already, where it holds it.
			int n = map.side(), column = originX + i - map.originX() - shiftX, row = originZ + j - map.originZ() - shiftZ;
			int shape = column >= 0 && column < n && row >= 0 && row < n ? map.shape(row * n + column, lower) : Heaps.NONE;
			if (shape == Heaps.NONE) shape = heaps.shape(lower, seed, a, b, now);
			heaped = (long) Heaps.mask(lower, shape, amount) << CloudPattern.FLOOR;
		}
		if (heaped != 0) {
			opacity = 6;
			parts[cell] |= 1;
		}
		bits |= heaped;
		if (bits == 0) return;
		int floor = deck;
		// Some regions of broken cloud sit a step higher.
		if (Math.max(cover, amount) < 0.7F && WeatherNoise.value(seed + 5, a / 260, b / 260) > 0.55) floor++;
		for (long left = bits; left != 0; left &= left - 1) {
			int bit = floor + Long.numberOfTrailingZeros(left) - CloudPattern.FLOOR;
			if (bit >= 0 && bit < BITS) out[bit >> 6] |= 1L << bit;
		}
		int lowest = floor + Long.numberOfTrailingZeros(bits) - CloudPattern.FLOOR;
		int highest = floor + 64 - Long.numberOfLeadingZeros(bits) - CloudPattern.FLOOR;
		low[cell] = (short) lowest;
		high[cell] = (short) highest;
		style[cell * 3] = (byte) (opacity << 3);
		style[cell * 3 + 1] = (byte) Math.round(Math.clamp((highest - lowest) * 4.0 / CloudMesher.THICKEST, 0, 1) * 15);
		style[cell * 3 + 2] = (byte) Math.round(Math.clamp(Math.max(0.3F, rain), 0, 1) * 15);
	}

	private float read(int field, int at, int n, float u, float v) {
		float[] f = fields[field];
		float north = f[at] + (f[at + 1] - f[at]) * u, south = f[at + n] + (f[at + n + 1] - f[at + n]) * u;
		return north + (south - north) * v;
	}

	/** The blocks of a column as of a moment 0..1 of the keyframe, for the checks. */
	public boolean filled(int i, int j, int bit, double at) {
		int word = (j * side + i) * WORDS + (bit >> 6);
		long was = before[word] >>> bit & 1, is = after[word] >>> bit & 1;
		if (was == is) return is != 0;
		return (at < moment(i, j, bit) ? was : is) != 0;
	}

	public double moment(int i, int j, int bit) {
		return 0.02 + (LATEST - 0.02) * Heaps.unit((originX + i) * 4096L + bit, originZ + j, time);
	}

	/** What a column was drawn from, for the checks: 1 the heaps, 2 cumulus cells, 4 an even sheet. */
	public int part(int i, int j) {
		return parts[j * side + i];
	}

	/** 0 (faint) to 6 (full), for the checks. */
	public int opacity(int i, int j) {
		return style[(j * side + i) * 3] >> 3 & 7;
	}

	public int side() {
		return side;
	}

	/** The step the flat base lies at. */
	public int deck() {
		return deck;
	}

	public int originX() {
		return originX;
	}

	public int originZ() {
		return originZ;
	}

	/**
	 * The faces between cloud and air at any time of the keyframe, ring by ring outwards, those that fade last. A vertex is
	 * x: cell east plus 1024 times cell south; y: step; z: shown from plus 256 times shown until (255ths of the keyframe),
	 * plus 65536 if it fades in and 131072 if it fades out. The bytes are those of {@link CloudMesher}.
	 */
	CloudMesher.Mesh mesh(int samples) {
		Out out = new Out(samples);
		int middle = side / 2;
		for (int ring = 0; ring <= middle; ring++) {
			for (int i = -ring; i <= ring; i++) {
				column(out, middle + i, middle - ring);
				if (ring > 0) column(out, middle + i, middle + ring);
			}
			for (int j = -ring + 1; j < ring; j++) {
				column(out, middle - ring, middle + j);
				column(out, middle + ring, middle + j);
			}
		}
		int quads = out.steady.position() / 64 + out.fading.position() / 64;
		ByteBuffer all = out.steady;
		if (all.remaining() < out.fading.position()) {
			all = ByteBuffer.allocateDirect(all.position() + out.fading.position()).order(ByteOrder.nativeOrder()).put(all.flip());
		}
		all.put(out.fading.flip());
		new CloudMesher.Mesh(out.fading, 0).recycle();
		return new CloudMesher.Mesh(all.flip().order(ByteOrder.nativeOrder()), quads);
	}

	private void column(Out out, int i, int j) {
		if (i < 0 || j < 0 || i >= side || j >= side) return;
		int cell = j * side + i;
		boolean any = false;
		for (int w = 0; w < WORDS; w++) any |= (before[cell * WORDS + w] | after[cell * WORDS + w]) != 0;
		if (!any) return;
		out.column(i, j, cell);
		// Faces 0 below, 1 above, 2..5 north, south, west, east.
		for (int face = 0; face < 6; face++) {
			int di = face == 4 ? -1 : face == 5 ? 1 : 0, dj = face == 2 ? -1 : face == 3 ? 1 : 0;
			int dk = face == 0 ? -1 : face == 1 ? 1 : 0;
			int x = i + di, z = j + dj;
			boolean outside = x < 0 || z < 0 || x >= side || z >= side;
			int run = 0, length = 0, when = -1;
			for (int bit = 0; bit <= BITS; bit++) {
				int code = bit == BITS ? -1 : face(i, j, bit, outside ? -1 : x, z, bit + dk);
				// Only sides join up a column.
				if (code != when || face < 2) {
					if (when >= 0) out.quad(face, run, run + length, when);
					run = bit;
					length = 0;
					when = code;
				}
				length++;
			}
		}
	}

	/** When the face of a block towards another is seen, as the vertex's z, or -1 for never. */
	private int face(int i, int j, int bit, int x, int z, int other) {
		int word = (j * side + i) * WORDS + (bit >> 6);
		boolean was = (before[word] >>> bit & 1) != 0, is = (after[word] >>> bit & 1) != 0;
		if (!was && !is) return -1;
		boolean otherWas = false, otherIs = false;
		if (x >= 0 && other >= 0 && other < BITS) {
			int there = (z * side + x) * WORDS + (other >> 6);
			otherWas = (before[there] >>> other & 1) != 0;
			otherIs = (after[there] >>> other & 1) != 0;
		}
		if (was && is && otherWas && otherIs) return -1;
		double from = 0, to = 2;
		int fades = 0;
		if (was != is) {
			double m = moment(i, j, bit);
			if (is) {
				from = m;
				fades = 1;
			} else {
				to = m + FADE;
				fades = 2;
			}
		}
		if (otherWas != otherIs) {
			double m = moment(x, z, other);
			if (otherIs) {
				// Covered once the newcomer is whole.
				if (m + FADE < to) {
					to = m + FADE;
					fades &= 1;
				}
			} else if (m > from) {
				from = m;
				fades &= 2;
			}
		} else if (otherIs) {
			return -1;
		}
		if (to <= from) return -1;
		int s = (int) Math.round(from * 255), e = to >= 1 ? 255 : (int) Math.round(to * 255);
		return s | e << 8 | fades << 16;
	}

	/** Writes the quads of a column, lit as {@link CloudMesher} lights them. */
	private final class Out {
		ByteBuffer steady = CloudMesher.take(), fading = CloudMesher.take();
		private final int samples;
		private int i, j, cell;

		Out(int samples) {
			this.samples = samples;
		}

		void column(int i, int j, int cell) {
			this.i = i;
			this.j = j;
			this.cell = cell;
		}

		void quad(int face, int y0, int y1, int when) {
			if (face == 1) y0 = y1;
			if (face == 0) y1 = y0;
			boolean fades = when >> 16 != 0;
			ByteBuffer to = fades ? fading : steady;
			if (to.remaining() < 64) {
				to = ByteBuffer.allocateDirect(to.capacity() * 2).order(ByteOrder.nativeOrder()).put(to.flip());
				if (fades) fading = to;
				else steady = to;
			}
			int[][] corners = switch (face) {
				case 0 -> new int[][] {{1, 0, 0}, {1, 1, 0}, {0, 1, 0}, {0, 0, 0}};
				case 1 -> new int[][] {{0, 0, 1}, {0, 1, 1}, {1, 1, 1}, {1, 0, 1}};
				case 2 -> new int[][] {{0, 0, 0}, {0, 0, 1}, {1, 0, 1}, {1, 0, 0}};
				case 3 -> new int[][] {{1, 1, 0}, {1, 1, 1}, {0, 1, 1}, {0, 1, 0}};
				case 4 -> new int[][] {{0, 1, 0}, {0, 1, 1}, {0, 0, 1}, {0, 0, 0}};
				default -> new int[][] {{1, 0, 0}, {1, 0, 1}, {1, 1, 1}, {1, 1, 0}};
			};
			int under = face == 0 ? rise(0.5F, y0, 1) << 4 | rise(0.5F, y0, -1) : -1;
			int bottom = low[cell];
			float thick = Math.max(1, high[cell] - bottom);
			for (int[] c : corners) {
				int y = c[2] == 0 ? y0 : y1;
				to.putFloat(i + c[0] + 1024 * (j + c[1])).putFloat(y).putFloat(when)
					.put((byte) (face | style[cell * 3]))
					.put((byte) Math.round(Math.clamp((y - bottom) / thick, 0, 1) * 255))
					.put((byte) (style[cell * 3 + 1] << 4 | style[cell * 3 + 2]))
					.put((byte) (under >= 0 ? under : rise(c[0], y, 1) << 4 | rise(c[0], y, -1)));
			}
		}

		/** The steepest angle from a point of the column up to those towards one side, 0..15. */
		private int rise(float x, int y, int way) {
			float steepest = 0;
			for (int k = 1; k <= samples; k++) {
				int at = i + way * k;
				if (at < 0 || at >= side) break;
				int top = high[j * side + at];
				if (top <= y) continue;
				float away = way > 0 ? k - x : x + k - 1;
				steepest = Math.max(steepest, (top - y) * 4 / (Math.max(away, 0.5F) * 12));
			}
			return steepest == 0 ? 0 : (int) Math.round(Math.atan(steepest) / (Math.PI / 2) * 15);
		}
	}
}
