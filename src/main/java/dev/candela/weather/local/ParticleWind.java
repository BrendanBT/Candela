package dev.candela.weather.local;

import dev.candela.debug.WindMarks;
import net.minecraft.client.particle.BaseAshSmokeParticle;
import net.minecraft.client.particle.CampfireSmokeParticle;
import net.minecraft.client.particle.FallingLeavesParticle;
import net.minecraft.client.particle.Particle;

/** How far the local wind carries one of the game's particles in a tick. Visual only. */
public final class ParticleWind {
	/** Share of the wind's speed a particle takes on. */
	private static final double DRAG = 0.4;

	private ParticleWind() {
	}

	private static boolean light(Particle particle) {
		return particle instanceof BaseAshSmokeParticle || particle instanceof CampfireSmokeParticle
			|| particle instanceof FallingLeavesParticle;
	}

	public static double stepX(Particle particle, double x, double y, double z) {
		if (!light(particle)) return 0;
		if (WindMarks.watching) WindMarks.particle(x, y, z);
		return LocalWind.sample(x, y, z).x() * DRAG / 20;
	}

	public static double stepZ(Particle particle, double x, double y, double z) {
		return light(particle) ? LocalWind.sample(x, y, z).z() * DRAG / 20 : 0;
	}
}
