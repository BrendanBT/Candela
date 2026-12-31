package dev.candela.particle.sand;

import dev.candela.Feature;
import dev.candela.particle.base.ElementInputs;
import dev.candela.particle.base.ParticleElement;

/** Sand stirred up under water. Draws nothing yet. */
public final class SandElement implements ParticleElement {
	@Override
	public String id() {
		return "sand";
	}

	@Override
	public float texel() {
		return 1.0F / 16.0F;
	}

	@Override
	public int count(ElementInputs in) {
		return 0;
	}

	@Override
	public Feature feature() {
		return Feature.UNDERWATER_PARTICLES;
	}
}
