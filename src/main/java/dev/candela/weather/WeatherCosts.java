package dev.candela.weather;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Time spent on the weather, part by part. {@link #add} may be called from any thread; the client thread ends each tick
 * with {@link #tick}. Worker parts and client thread parts are never added up together.
 */
public final class WeatherCosts {
	public enum Part {
		CLIMATE(false), LARGE(true), COLUMNS(true), CELLS(true), SHEETS(true), STAMP(true), FILL(true), SOLVE(true), SEA(true),
		SURVEY(false);

		/** Whether the part runs on a worker rather than the client thread. */
		public final boolean worker;

		Part(boolean worker) {
			this.worker = worker;
		}
	}

	private static final Part[] PARTS = Part.values();
	private static final int WINDOW = 100;
	private static final AtomicLongArray total = new AtomicLongArray(PARTS.length);
	/** The totals at the end of each of the last ticks. */
	private static final long[][] past = new long[WINDOW][PARTS.length];
	private static int at;

	private WeatherCosts() {
	}

	public static void add(Part part, long nanos) {
		total.addAndGet(part.ordinal(), nanos);
	}

	/** Nanoseconds since the game started. */
	public static long total(Part part) {
		return total.get(part.ordinal());
	}

	public static synchronized void tick() {
		for (int i = 0; i < PARTS.length; i++) past[at][i] = total.get(i);
		at = (at + 1) % WINDOW;
	}

	/** Empties the last {@value #WINDOW} ticks, for when the weather stops being ticked. */
	static synchronized void rest() {
		for (int tick = 0; tick < WINDOW; tick++) tick();
	}

	/** Nanoseconds in the last {@value #WINDOW} ticks. */
	public static synchronized long recent(Part part) {
		return total(part) - past[at][part.ordinal()];
	}

	/** One line: milliseconds of each part in the last {@value #WINDOW} ticks. */
	public static String report() {
		StringBuilder worker = new StringBuilder("worker"), client = new StringBuilder("client");
		for (Part part : PARTS) {
			(part.worker ? worker : client).append(String.format(Locale.ROOT, " %s %.2f",
					part.name().toLowerCase(Locale.ROOT), recent(part) / 1e6));
		}
		return worker.append(" | ").append(client).append(" ms per ").append(WINDOW).append(" ticks").toString();
	}
}
