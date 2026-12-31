package dev.candela.particle.base;

import dev.candela.Settings;
import dev.candela.debug.WeatherDebug;
import dev.candela.render.GpuTimer;
import java.util.Map;
import java.util.stream.Collectors;

/** What each element draws and costs, for the debug screen and the tests. */
public final class ElementCost {
	private static final int FRAMES = 60;
	private static final Map<String, Entry> ENTRIES = Settings.ELEMENTS.stream().collect(Collectors.toMap(id -> id, id -> new Entry()));
	private static long spent;

	/** One element's numbers. */
	static final class Entry {
		/** Specks drawn in this frame. */
		int quads;
		/** Of this frame's prepare so far. */
		long nanos;
		private final long[] prepares = new long[FRAMES];
		private int measured;
		private final GpuTimer[] timers = {new GpuTimer(), new GpuTimer()};
		private final boolean[] drawn = new boolean[2];

		void prepared(long time) {
			prepares[measured++ % FRAMES] = time;
			// Keeps the place in the ring, and that it is full.
			if (measured == 2 * FRAMES) measured = FRAMES;
		}

		/** The timer for a pass that is about to be drawn. */
		GpuTimer timer(boolean veil) {
			drawn[veil ? 1 : 0] = true;
			return timers[veil ? 1 : 0];
		}
	}

	private ElementCost() {
	}

	static Entry of(String id) {
		Entry entry = ENTRIES.get(id);
		if (entry == null) throw new IllegalArgumentException("No particle element " + id);
		return entry;
	}

	static void newFrame() {
		spent = 0;
		for (Entry entry : ENTRIES.values()) {
			for (int i = 0; i < 2; i++) {
				entry.drawn[i] = false;
				entry.timers[i].always = WeatherDebug.on();
			}
		}
	}

	static void spend(long nanos) {
		spent += nanos;
	}

	/** Specks drawn in the last frame. */
	public static int quads(String id) {
		return of(id).quads;
	}

	/** Milliseconds of the element's part of prepare, the mean of 60 frames. */
	public static double cpu(String id) {
		Entry entry = of(id);
		long sum = 0;
		for (long time : entry.prepares) sum += time;
		return sum / 1.0E6 / Math.clamp(entry.measured, 1, FRAMES);
	}

	/** Milliseconds of prepare and both stages in the last frame, all elements together. */
	public static double cpu() {
		return spent / 1.0E6;
	}

	/** GPU milliseconds of the pass with whole or with see-through specks, 0 if it was not drawn. */
	public static double gpu(String id, boolean veil) {
		Entry entry = of(id);
		return entry.drawn[veil ? 1 : 0] ? entry.timers[veil ? 1 : 0].milliseconds() : 0;
	}

	public static double gpu(String id) {
		return gpu(id, false) + gpu(id, true);
	}
}
