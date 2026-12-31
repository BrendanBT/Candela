package dev.candela.weather.model;

/** Where a score stands among all the scores a place has over time: it decides rain and measured fog. */
public final class Rank {
	/** The score at every 32nd of its spread, measured by a script. */
	private static final double[] TABLE = {-1.6, -0.988, -0.831, -0.721, -0.634, -0.558, -0.492, -0.432, -0.376, -0.324, -0.275,
			-0.226, -0.18, -0.134, -0.09, -0.045, -0.001, 0.043, 0.087, 0.131, 0.176, 0.222, 0.271, 0.321, 0.373, 0.429,
			0.488, 0.554, 0.629, 0.716, 0.826, 0.984, 1.6};

	/** The same for the score that decides rain, fronts and lows in it. */
	private static final double[] DECIDING = {-1.967, -0.869, -0.711, -0.603, -0.517, -0.443, -0.379, -0.319, -0.265, -0.212,
			-0.162, -0.113, -0.066, -0.018, 0.029, 0.075, 0.123, 0.17, 0.218, 0.268, 0.319, 0.373, 0.43, 0.491, 0.557, 0.63,
			0.714, 0.81, 0.926, 1.072, 1.27, 1.568, 3.101};

	private Rank() {
	}

	/** 0..1, even over time and place. */
	public static double of(double score) {
		return of(TABLE, score);
	}

	static double deciding(double score) {
		return of(DECIDING, score);
	}

	private static double of(double[] table, double score) {
		if (score <= table[0]) return 0;
		for (int i = 1; i < table.length; i++) {
			if (score < table[i]) return (i - 1 + (score - table[i - 1]) / (table[i] - table[i - 1])) / (table.length - 1);
		}
		return 1;
	}
}
