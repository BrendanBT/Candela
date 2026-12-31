package dev.candela.particle;

import dev.candela.weather.falls.SprayPlan;
import java.util.ArrayList;
import java.util.List;

/** The faked mist at each fall: as dense as the real mist there, which follows the water the fall puts into the air. */
final class MistSources {
	private MistSources() {
	}

	static List<FauxPuffs.Source> of(List<Emitter> emitters, SprayPlan.Level level) {
		List<FauxPuffs.Source> out = new ArrayList<>();
		for (Emitter e : emitters) {
			if (e.kind() == Emitter.Kind.BURST) {
				// Clusters of drops for the far view; the burst alive, turned back into the fall's amount.
				float thrown = e.rate() * 0.8F / (0.65F * level.drops());
				if (thrown > 0.3F) {
					out.add(new FauxPuffs.Source(e.x(), e.y(), e.z(), e.halfX(), e.halfZ(), e.open(), Math.round(10 + 5 * thrown), 0.6F, 1.4F, 0.9F, 0.9F, true));
				}
			}
			if (e.kind() != Emitter.Kind.MIST) continue;
			// The real mist alive, turned back into the fall's amount of water.
			float amount = e.rate() * e.linger() * (float) SprayPlan.MIST_LIFE / level.mist();
			out.add(new FauxPuffs.Source(e.x(), e.y(), e.z(), e.halfX(), e.halfZ(), e.open(), Math.round(16 + 8 * amount),
				Math.min(2.6F, 1.3F + 0.25F * amount), Math.min(0.85F, 0.55F + 0.07F * amount), Math.min(1.0F, 0.55F + 0.1F * amount), 4.5F * e.linger(), false));
		}
		return out;
	}
}
