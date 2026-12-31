package dev.candela.particle.wind;

import dev.candela.particle.base.ElementInputs;
import dev.candela.particle.base.ParticleElement;

/** Dust and leaves in the wind. Draws nothing yet. */
public final class WindElement implements ParticleElement {
	@Override
	public String id() {
		return "wind";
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
