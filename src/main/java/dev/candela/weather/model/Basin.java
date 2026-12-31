package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

/** How far a place lies inside a bowl that holds cold air. */
final class Basin {
	private static final double[] REACH = {160, 384, 640};
	private static final double[][] AROUND = {{1, 0}, {0.7071, 0.7071}, {0, 1}, {-0.7071, 0.7071}, {-1, 0},
			{-0.7071, -0.7071}, {0, -1}, {0.7071, -0.7071}};

	private Basin() {
	}

	/**
	 * Writes into {@code out} how closed in the place is, 0..1, and the height the pool of cold air fills to. One way
	 * out may stay open.
	 */
	static void at(DoubleBinaryOperator height, double x, double z, double[] out) {
		double here = height.applyAsDouble(x, z);
		double lowest = Double.MAX_VALUE, second = Double.MAX_VALUE;
		for (double[] to : AROUND) {
			double rim = 0;
			for (double reach : REACH) rim = Math.max(rim, height.applyAsDouble(x + to[0] * reach, z + to[1] * reach) - here);
			if (rim < lowest) {
				second = lowest;
				lowest = rim;
			} else second = Math.min(second, rim);
		}
		out[0] = Curves.smooth(6, 60, second);
		out[1] = here + 0.6 * second;
	}
}
