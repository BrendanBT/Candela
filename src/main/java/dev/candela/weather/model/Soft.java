package dev.candela.weather.model;

import java.util.function.DoubleBinaryOperator;

/**
 * A value of the land read on a lattice and joined between its points, so that no hard edge of it, a shore or a wall,
 * makes a step in the weather.
 */
final class Soft {
	private static final double SPACING = 96;

	private Soft() {
	}

	static double at(DoubleBinaryOperator value, double x, double z) {
		double u = x / SPACING, v = z / SPACING;
		double i = Math.floor(u), j = Math.floor(v), fx = u - i, fz = v - j;
		double near = Curves.lerp(value.applyAsDouble(i * SPACING, j * SPACING),
				value.applyAsDouble((i + 1) * SPACING, j * SPACING), fx);
		double far = Curves.lerp(value.applyAsDouble(i * SPACING, (j + 1) * SPACING),
				value.applyAsDouble((i + 1) * SPACING, (j + 1) * SPACING), fx);
		return Curves.lerp(near, far, fz);
	}
}
