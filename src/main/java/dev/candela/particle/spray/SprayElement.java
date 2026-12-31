package dev.candela.particle.spray;

import dev.candela.particle.base.ElementInputs;
import dev.candela.particle.base.ParticleElement;

/** Drops torn off the crests of the open sea. Draws nothing yet. */
public final class SprayElement implements ParticleElement {
	@Override
	public String id() {
		return "spray";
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
