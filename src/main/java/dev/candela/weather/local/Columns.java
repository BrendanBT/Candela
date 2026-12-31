package dev.candela.weather.local;

/** Column tops on the 2-block grid: the highest y plus one of any block in a cell. Cells are block coordinates / 2. */
interface Columns {
	/** Top without leaves, or NaN where nothing is known. */
	float solid(int cellX, int cellZ);

	/** Top with leaves, or NaN where nothing is known. */
	float leaf(int cellX, int cellZ);

	boolean wet(int cellX, int cellZ);

	/** Whether the cell reads differently than at the copy before this one. */
	default boolean changed(int cellX, int cellZ) {
		return false;
	}
}
