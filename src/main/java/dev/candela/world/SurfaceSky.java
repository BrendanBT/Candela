package dev.candela.world;

import dev.candela.Settings;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;

/**
 * The game takes the sky and fog colour from the biome at the camera, so a cave biome at the bottom of a ravine darkens
 * the whole sky above. Below the surface, both come from the biome at the surface over the camera instead.
 */
public final class SurfaceSky {
	/** How far around the camera's column the surface is looked for: a ravine's own floor is not the surface. */
	private static final int REACH = 32;
	private static final EnvironmentAttributeProbe ABOVE = new EnvironmentAttributeProbe();
	private static Level level;
	private static Vec3 last;
	private static double height;
	private static float weight;
	/** The surface's fog colour over the camera's own, for the haze on sky pixels. */
	private static final Vector3f RATIO = new Vector3f(1);

	private SurfaceSky() {
	}

	/** Follows each tick of the camera's probe. */
	public static void tick(EnvironmentAttributeProbe probe, Level world, Vec3 at) {
		if (probe != camera().attributeProbe()) return;
		boolean jumped = world != level || at.distanceToSqr(last) > 64 * 64;
		level = world;
		last = at;
		RATIO.set(1);
		int surface = world.getSeaLevel();
		for (int x = -1; x <= 1; x++) {
			for (int z = -1; z <= 1; z++) {
				surface = Math.max(surface, world.getHeight(Heightmap.Types.MOTION_BLOCKING,
					Mth.floor(at.x) + x * REACH, Mth.floor(at.z) + z * REACH));
			}
		}
		height = jumped ? surface : Mth.lerp(0.1, height, surface);
		float under = (float) Math.clamp((height - at.y - 4) / 12, 0, 1);
		weight = jumped ? under : Mth.lerp(0.2F, weight, under);
		if (jumped) ABOVE.reset();
		ABOVE.tick(world, new Vec3(at.x, height + 1, at.z));
	}

	/** The value the camera's probe should give. */
	@SuppressWarnings("unchecked")
	public static <T> T choose(EnvironmentAttributeProbe probe, EnvironmentAttribute<T> attribute, float partial, T here) {
		if (attribute != EnvironmentAttributes.SKY_COLOR && attribute != EnvironmentAttributes.FOG_COLOR) return here;
		if (!Settings.enabled || weight < 0.001F || level == null) return here;
		Camera camera = camera();
		if (probe != camera.attributeProbe() || camera.getFogType() != FogType.NONE
				|| level.dimensionType().skybox() != DimensionType.Skybox.OVERWORLD) return here;
		Vector3fc above = (Vector3fc) ABOVE.getValue(attribute, partial);
		Vector3f chosen = new Vector3f((Vector3fc) here).lerp(above, weight);
		if (attribute == EnvironmentAttributes.SKY_COLOR) return (T) chosen;
		// The fog colour also tints the terrain and the air around the camera, so the game keeps the camera's own.
		Vector3fc own = (Vector3fc) here;
		RATIO.set(chosen.x / Math.max(own.x(), 0.001F), chosen.y / Math.max(own.y(), 0.001F), chosen.z / Math.max(own.z(), 0.001F));
		return here;
	}

	/** The haze colour of the sky, from the fog colour the game made of the camera's own. */
	public static Vector3f skyHaze(Vector4f fog) {
		Vector3f colour = new Vector3f(fog.x, fog.y, fog.z);
		if (weight < 0.001F || !Settings.enabled || camera().getFogType() != FogType.NONE) return colour;
		return colour.mul(RATIO).min(new Vector3f(1));
	}

	private static Camera camera() {
		return Minecraft.getInstance().gameRenderer.mainCamera();
	}
}
