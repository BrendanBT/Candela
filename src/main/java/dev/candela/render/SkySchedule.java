package dev.candela.render;

/**
 * When the sky's table is redrawn and how the new one comes in: a redraw takes some frames into the hidden
 * table, which is then faded over about as long as it was since the last. No GPU here, so it can be checked.
 */
public final class SkySchedule {
	/** Steps of one redraw: the air's two tables, the grade, then the strips. */
	public static final int STRIPS = 8, STEPS = 3 + STRIPS;

	/** The table last finished; the other is free once the fade is over. */
	public int front;
	/** The redraw's next step, -1 while none runs. */
	public int step = -1;
	/** Share of the front table shown. */
	public float fade = 1;
	/** Whether there is a sky to show at all. */
	public boolean ready;
	private boolean jumped;
	private float fadeSeconds = 1, since;

	public void reset() {
		ready = false;
		step = -1;
		fade = 1;
	}

	/** Moves the fade on by a frame and says whether that changed what is shown. */
	public boolean fade(float seconds) {
		since += seconds;
		if (fade >= 1) return false;
		fade = Math.min(1, fade + seconds / fadeSeconds);
		return true;
	}

	/** Whether a redraw may start: none runs and the hidden table is no longer seen. */
	public boolean free() {
		return step < 0 && fade >= 1;
	}

	/** Starts a redraw. {@code jump}: the time was set, so it is done at once and faded in over a second. */
	public void start(boolean jump) {
		step = 0;
		jumped = jump;
	}

	/** Whether this frame runs the whole redraw. */
	public boolean atOnce() {
		return !ready || jumped;
	}

	/** A step has been drawn; after the last the new table takes over. True then. */
	public boolean drawn() {
		if (++step < STEPS) return false;
		step = -1;
		front = 1 - front;
		fadeSeconds = jumped ? 1 : Math.clamp(since, 0.25F, 5.0F);
		fade = ready ? 0 : 1;
		since = 0;
		ready = true;
		jumped = false;
		return true;
	}
}
