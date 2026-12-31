package dev.candela.weather.cave;

import java.util.List;

/**
 * One connected roofed space. {@code volume} is its roofed air in blocks, {@code floorArea} the block columns it covers,
 * {@code clearHeight} the tallest unbroken floor-to-roof air of any column. {@code continues}: it leaves the grid or
 * meets unread cells, so these three are only lower limits, and without openings it is not known to be sealed: see
 * {@link #wayOutUnknown}.
 */
public record CaveRegion(int volume, int floorArea, int clearHeight, boolean continues, float openness, List<CaveOpening> openings) {
	public boolean sealed() {
		return openings.isEmpty() && !continues;
	}

	/**
	 * No opening was found, but the space goes on past what was read: its way out may be there. {@code openness} is 0;
	 * take a mild default, not a sealed room.
	 */
	public boolean wayOutUnknown() {
		return openings.isEmpty() && continues;
	}
}
