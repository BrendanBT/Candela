package dev.candela.particle;

/**
 * One source for the simulation, in world blocks: the middle of its footprint at the surface the water lands on, half its
 * width each way, its height, which sides are open (bits: +x, -x, +z, -z), how many to make a second and how long mist lasts.
 */
public record Emitter(Kind kind, double x, double y, double z, float halfX, float height, float halfZ, int open, float rate, float linger,
		boolean frost) {
	public enum Kind {
		/** The debug fountain of grit. */
		FOUNTAIN,
		/** Drops tearing off the falling column. */
		SHED,
		/** Drops bursting where it lands. */
		BURST,
		MIST
	}
}
