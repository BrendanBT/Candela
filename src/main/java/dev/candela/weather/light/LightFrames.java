package dev.candela.weather.light;

/**
 * Which of three slots are blended, which is free to be filled, and how far the blend has gone. Times are in ticks.
 * The blend never jumps: a new slot comes in only once the older one has no weight left.
 */
public final class LightFrames {
	public static final int SLOTS = 3;
	/** The shortest blend, so no share changes by more than a fortieth a tick. */
	public static final double SHORTEST = 40;
	/** What is left of a blend when time jumps runs out in this long. */
	private static final double HURRY = 20;

	private int older = -1, newer = -1, ready = -1;
	private double readyTime, start, end, from;
	private boolean jumped;

	/** Whether any keyframe can be shown. */
	public boolean shown() {
		return newer >= 0;
	}

	public int older() {
		return older;
	}

	public int newer() {
		return newer;
	}

	/** A slot neither shown nor waiting, or -1. */
	public int free() {
		if (ready >= 0) return -1;
		for (int i = 0; i < SLOTS; i++) {
			if (i != older && i != newer) return i;
		}
		return -1;
	}

	/** When the blend now running ends; a keyframe after it should be made for a later time. */
	public double end() {
		return end;
	}

	/** A slot holds a finished, uploaded keyframe made for that time. */
	public void ready(int slot, double time) {
		ready = slot;
		readyTime = time;
	}

	/** The share of the newer keyframe. */
	public float weight(double now) {
		if (end <= start) return 1;
		return (float) (from + (1 - from) * Math.clamp((now - start) / (end - start), 0, 1));
	}

	/** Brings in a waiting keyframe once the blend is done. Call before reading the weight. */
	public void advance(double now) {
		if (ready < 0) return;
		if (newer < 0) {
			older = newer = ready;
			start = end = now;
		} else {
			if (weight(now) < 1) return;
			older = newer;
			newer = ready;
			start = now;
			end = jumped ? now + SHORTEST : Math.max(readyTime, now + SHORTEST);
		}
		from = 0;
		jumped = false;
		ready = -1;
	}

	/** The sun has jumped: drop what waits, finish this blend soon and ease into what is built next. */
	public void jump(double now) {
		float weight = weight(now);
		ready = -1;
		jumped = true;
		if (weight >= 1) return;
		end = Math.min(end - now, HURRY) + now;
		from = weight;
		start = now;
	}
}
