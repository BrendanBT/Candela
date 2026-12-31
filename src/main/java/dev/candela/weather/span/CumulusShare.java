package dev.candela.weather.span;

import dev.candela.weather.model.Kind;

/** How much of the sky round each cell the cumulus stamped on a map covers. */
final class CumulusShare {
	/** Cells each way: the cumulus come in blobs of 400 to 600 blocks, a mean over less would only copy them. */
	private static final int REACH = 40;

	private int side;
	/** Cells with cumulus above and left of each corner; none before the first map is read. */
	private int[] sums;

	void read(SpanMap map) {
		if (map.side() != side) {
			side = map.side();
			sums = new int[(side + 1) * (side + 1)];
		}
		int wide = side + 1;
		for (int row = 0; row < side; row++) {
			int sum = 0;
			for (int column = 0; column < side; column++) {
				if (cumulus(map, row * side + column)) sum++;
				sums[(row + 1) * wide + column + 1] = sums[row * wide + column + 1] + sum;
			}
		}
	}

	private static boolean cumulus(SpanMap map, int cell) {
		for (int span = 0; span < map.count(cell); span++) {
			int kind = map.kind(cell, span);
			if (kind >= Kind.CUMULUS_HUMILIS && kind <= Kind.CUMULONIMBUS && map.density(cell, span) > 0.2F) return true;
		}
		return false;
	}

	/** The share of the cells round a cell that have cumulus, of those the map holds. */
	double at(int cell) {
		if (sums == null) return 0;
		int column = cell % side, row = cell / side, wide = side + 1;
		int west = Math.max(0, column - REACH), east = Math.min(side, column + REACH + 1);
		int north = Math.max(0, row - REACH), south = Math.min(side, row + REACH + 1);
		int sum = sums[south * wide + east] - sums[south * wide + west] - sums[north * wide + east] + sums[north * wide + west];
		return sum / (double) ((east - west) * (south - north));
	}
}
