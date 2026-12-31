package dev.candela.weather.light;

import dev.candela.weather.span.SpanMap;

/** Columns of cloud and fog, as {@link SpanMap} holds them. Only read. */
public interface SpanSource {
	/** The column of a place, or -1 outside. */
	int cell(double x, double z);

	int count(int cell);

	int base(int cell, int span);

	int top(int cell, int span);

	float density(int cell, int span);

	static SpanSource of(SpanMap map) {
		return new SpanSource() {
			@Override
			public int cell(double x, double z) {
				return map.cell(x, z);
			}

			@Override
			public int count(int cell) {
				return map.count(cell);
			}

			@Override
			public int base(int cell, int span) {
				return map.base(cell, span);
			}

			@Override
			public int top(int cell, int span) {
				return map.top(cell, span);
			}

			@Override
			public float density(int cell, int span) {
				return map.density(cell, span);
			}
		};
	}
}
