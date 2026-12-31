package dev.candela.particle.fallmist;

import dev.candela.particle.base.ElementInputs;
import dev.candela.particle.base.ParticleElement;

/** Mist and drops at waterfalls. Draws nothing yet. */
public final class FallmistElement implements ParticleElement {
	@Override
	public String id() {
		return "fallmist";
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
