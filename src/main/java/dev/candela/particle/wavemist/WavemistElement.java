package dev.candela.particle.wavemist;

import dev.candela.particle.base.ElementInputs;
import dev.candela.particle.base.ParticleElement;

/** Drops and puffs where waves break on the shore. Draws nothing yet. */
public final class WavemistElement implements ParticleElement {
	@Override
	public String id() {
		return "wavemist";
	}

	@Override
	public float texel() {
		return 1.0F / 16.0F;
	}

	@Override
	public int count(ElementInputs in) {
		return 0;
	}
}
