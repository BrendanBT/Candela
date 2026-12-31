package dev.candela.weather.falls;

/**
 * One body of falling water: the box of its columns, how many there are, and what it lands on. {@code foot} is the lowest
 * falling block, {@code top} the block above the highest.
 */
public record Fall(int minX, int maxX, int minZ, int maxZ, int columns, int foot, int top, Splash splash) {
	public enum Splash {
		/** The foot hangs in air, or in ground that is not loaded. */
		NONE,
		WATER,
		ROCK
	}

	public int height() {
		return this.top - this.foot;
	}

	public double centreX() {
		return (this.minX + this.maxX + 1) * 0.5;
	}

	public double centreZ() {
		return (this.minZ + this.maxZ + 1) * 0.5;
	}

	/** Height of the surface the water lands on. */
	public double surface() {
		return this.splash == Splash.WATER ? this.foot - 0.11 : this.foot + 0.02;
	}

	/** Kilograms of water in the air each second, from width and height: 0 to 6. A stand-in, the game has no flow. */
	public double strength() {
		return Math.min(6.0, 0.04 * this.columns * Math.max(0, Math.min(this.height(), 32) - 2));
	}
}
