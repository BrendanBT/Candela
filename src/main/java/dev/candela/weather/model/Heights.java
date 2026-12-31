package dev.candela.weather.model;

/** Real altitude in metres above the sea, squashed so the whole sky fits into blocks. */
public final class Heights {
	public static final double SEA_Y = 63;
	private static final double[] METRES = {0, 2000, 7000, 12000};
	private static final double[] BLOCKS = {63, 256, 416, 544};

	private Heights() {
	}

	public static double blocks(double metres) {
		return map(metres, METRES, BLOCKS);
	}

	public static double metres(double y) {
		return map(y, BLOCKS, METRES);
	}

	/** Linear between the knots; the end segments carry on past them. */
	private static double map(double value, double[] from, double[] to) {
		int i = 0;
		while (i < from.length - 2 && value > from[i + 1]) i++;
		return to[i] + (value - from[i]) * (to[i + 1] - to[i]) / (from[i + 1] - from[i]);
	}
}
