package dev.candela.perf;

/**
 * The last drawn frames: when each was done, how many pictures had been shown by then and which unbroken run it belongs to.
 * Written once per drawn frame on the render thread, without allocation.
 */
public final class FrameLog {
	public static final int CAPACITY = 2048;
	/** The log of the running game. */
	public static final FrameLog LIVE = new FrameLog();

	private final long[] at = new long[CAPACITY];
	private final long[] shown = new long[CAPACITY];
	private final int[] run = new int[CAPACITY];
	private long frames, pictures, lastPresents = -1L;
	private int current;

	/**
	 * One drawn frame. {@code presents} is frame generation's count of shown pictures; it is read only while
	 * {@code generating}, and may start again from nothing whenever frame generation is opened anew.
	 */
	public void mark(long now, boolean generating, long presents) {
		long added = 1L;
		if (!generating) {
			lastPresents = -1L;
		} else {
			// The first frame after a change has nothing to count from, so it counts as itself.
			if (lastPresents >= 0L && presents >= lastPresents) added = presents - lastPresents;
			lastPresents = presents;
		}
		pictures += added;
		int i = (int) (frames++ & (CAPACITY - 1));
		at[i] = now;
		shown[i] = pictures;
		run[i] = current;
	}

	/** Nothing is being drawn, as with a minimised window: the time until the next frame is not a frame time. */
	public void pause() {
		current++;
	}

	int size() {
		return (int) Math.min(frames, CAPACITY);
	}

	/** Nanoseconds that the frame {@code back} frames before the newest took, or 0 if that is not known. */
	long interval(int back) {
		if (back + 1 >= size()) return 0L;
		int i = index(back), before = index(back + 1);
		return run[i] == run[before] ? at[i] - at[before] : 0L;
	}

	/** Pictures shown for that frame; only meaningful where {@link #interval} is known. */
	long shownFor(int back) {
		return shown[index(back)] - shown[index(back + 1)];
	}

	long age(int back) {
		return at[index(0)] - at[index(back)];
	}

	private int index(int back) {
		return (int) (frames - 1 - back & (CAPACITY - 1));
	}
}
