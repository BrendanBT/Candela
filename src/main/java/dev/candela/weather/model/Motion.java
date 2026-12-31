package dev.candela.weather.model;

/**
 * How far the air at each level has lately been lifted (+) or has sunk, in km: the fronts, the dry slot, the pressure,
 * the jet and the moist stream. A function of the moment and the place only. Reused.
 */
final class Motion {
	/** How much the pressure moves each level. */
	private static final double[] PRESSURE = {0.3, 1, 1, 0.6};

	final double[] z = new double[4];
	/** What the lie of the land adds: it makes cloud and clears it, never rain. */
	final double[] ground = new double[4];

	/** Without {@code large} the fronts alone stand in for the flow: it does not change and has no jet. */
	void at(Large large, Remote remote, Front front, double p, double lift, double shadow) {
		double change = large != null ? large.change : 0;
		// A high wears a front's lift away.
		double hold = 1 - Curves.smooth(0.5, 2, p);
		for (int i = 0; i < z.length; i++) {
			double up, down;
			if (large != null) {
				up = large.up[i];
				down = large.down[i];
			} else {
				double share = i == 0 ? front.low : i == 3 ? front.high : front.mid;
				up = Large.WARM_KM[i] * share;
				down = Large.BEHIND_KM[i] * front.clearing;
			}
			z[i] = up * hold - down - PRESSURE[i] * (0.3 * p + 2 * change);
			ground[i] = i == 0 ? 0.6 * lift - 1.2 * shadow : i == 1 ? 0.7 * lift - shadow : 0.3 * lift - 0.5 * shadow;
		}
		if (large == null) return;
		Jet jet = remote.jet;
		double aloft = 0.3 * jet.lift + 0.25 * jet.waveLift + 0.5 * jet.unusual + 0.2 * remote.air.lee;
		z[1] -= 0.4 * large.slot;
		z[2] -= 0.4 * large.slot;
		for (int i = 1; i < z.length; i++) z[i] += aloft;
		z[1] += 0.5 * remote.stream;
	}
}
