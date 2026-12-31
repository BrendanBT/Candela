package dev.candela.particle.snow;

import dev.candela.particle.base.ElementInputs;
import dev.candela.particle.base.ParticleElement;

/** Snow drifting over the ground. Draws nothing yet. */
public final class SnowElement implements ParticleElement {
	@Override
	public String id() {
		return "snow";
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
