package dev.candela.weather.cloud;

import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import org.joml.Vector3fc;

/**
 * What lights the clouds this frame, read from the same sources as the game's sky and the mod's own lighting. The shader
 * makes all colours from it, so light follows the sun with no new mesh.
 *
 * @param sunX   towards the sun, which moves in the east-west upright plane
 * @param sunY   below zero once the sun has set; the moon is then opposite
 * @param moon   0 at new moon to 1 at full
 * @param glow   light through thin parts, 0 or 1
 * @param shadow strength of a cloud's own shadow
 * @param sky    the game's sky colour
 */
record CloudLight(float sunX, float sunY, float moon, float rain, float thunder, float glow, float shadow, Vector3fc sky) {
	/** Three vec4 of the uniform block. */
	static final int BYTES = 48;

	static CloudLight now(CloudQuality quality, float partial) {
		Minecraft client = Minecraft.getInstance();
		ClientLevel level = client.level;
		EnvironmentAttributeProbe probe = client.gameRenderer.mainCamera().attributeProbe();
		float angle = probe.getValue(EnvironmentAttributes.SUN_ANGLE, partial) * (float) (Math.PI / 180);
		int phase = probe.getValue(EnvironmentAttributes.MOON_PHASE, partial).index();
		Vector3fc sky = probe.getValue(EnvironmentAttributes.SKY_COLOR, partial);
		return new CloudLight((float) -Math.sin(angle), (float) Math.cos(angle), 0.5F + 0.5F * (float) Math.cos(phase * Math.PI / 4),
			level.getRainLevel(partial), level.getThunderLevel(partial), quality.edgeGlow() ? 1 : 0, quality.shade() > 0 ? 1 : 0,
			sky);
	}

	void write(ByteBuffer out) {
		out.putFloat(sunX).putFloat(sunY).putFloat(0).putFloat(moon)
			.putFloat(rain).putFloat(thunder).putFloat(glow).putFloat(shadow)
			.putFloat(sky.x()).putFloat(sky.y()).putFloat(sky.z()).putFloat(SpanColumns.testSolid ? 1 : 0);
	}
}
