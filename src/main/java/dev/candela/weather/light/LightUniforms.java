package dev.candela.weather.light;

import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/** Reads the sky from the game and fills the uniform block. */
final class LightUniforms {
	private static final int FLASHES = 2;
	private final double[] places = new double[FLASHES * 3];
	private final float[] strengths = new float[FLASHES];
	private float drama = 1;
	/** When the first keyframe was shown: it eases in over two seconds. */
	private double since = Double.NaN;

	void flash(int slot, double x, double y, double z, float strength) {
		places[slot * 3] = x;
		places[slot * 3 + 1] = y;
		places[slot * 3 + 2] = z;
		strengths[slot] = strength;
	}

	void drama(float strength) {
		drama = strength;
	}

	double now() {
		Minecraft client = Minecraft.getInstance();
		return client.level.getGameTime() + (double) client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
	}

	double sunAngle() {
		float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		return probe().getValue(EnvironmentAttributes.SUN_ANGLE, partial) * (Math.PI / 180);
	}

	private static EnvironmentAttributeProbe probe() {
		return Minecraft.getInstance().gameRenderer.mainCamera().attributeProbe();
	}

	void write(ByteBuffer out, @Nullable LightBuilds builds) {
		Minecraft client = Minecraft.getInstance();
		LightFrames frames = builds == null ? null : builds.frames();
		if (client.level == null || frames == null || !frames.shown()) {
			since = Double.NaN;
			// Not valid: the shader reads full light. A high white sun keeps the looks sane.
			for (int i = 0; i < CloudLightVolume.BYTES / 4; i++) out.putFloat(i == 17 || i == 23 ? 1 : 0);
			return;
		}
		float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Vec3 camera = client.gameRenderer.mainCamera().position();
		LightVolume older = builds.volume(frames.older()), newer = builds.volume(frames.newer());
		LightGrid grid = newer.grid();
		double now = now();
		if (!(now >= since)) since = now;
		place(out, camera, older, frames.weight(now));
		place(out, camera, newer, 0);
		out.putFloat(1.0F / grid.cell()).putFloat(1.0F / grid.step()).putFloat(grid.levels()).putFloat(grid.tiles());
		out.putFloat(grid.side()).putFloat(1.0F / grid.width()).putFloat(1.0F / grid.height())
			.putFloat((float) Math.min(1, (now - since) / LightFrames.SHORTEST));
		LightSun sun = LightSun.of(sunAngle());
		out.putFloat(sun.x()).putFloat(sun.y()).putFloat(0).putFloat(sun.moon() ? 1 : 0);
		int phase = probe().getValue(EnvironmentAttributes.MOON_PHASE, partial).index();
		out.putFloat(client.level.getRainLevel(partial)).putFloat(client.level.getThunderLevel(partial))
			.putFloat(0.5F + 0.5F * (float) Math.cos(phase * Math.PI / 4)).putFloat(drama);
		Vector3fc sky = probe().getValue(EnvironmentAttributes.SKY_COLOR, partial);
		out.putFloat(sky.x()).putFloat(sky.y()).putFloat(sky.z()).putFloat(grid.cell());
		for (int i = 0; i < FLASHES; i++) {
			out.putFloat((float) (places[i * 3] - camera.x)).putFloat((float) (places[i * 3 + 1] - camera.y))
				.putFloat((float) (places[i * 3 + 2] - camera.z)).putFloat(strengths[i]);
		}
	}

	/** The camera on a keyframe's window: across, down, its height above the lowest box, and the blend. */
	private static void place(ByteBuffer out, Vec3 camera, LightVolume volume, float weight) {
		out.putFloat((float) (camera.x - volume.originX())).putFloat((float) (camera.z - volume.originZ()))
			.putFloat((float) (camera.y - volume.grid().baseY())).putFloat(weight);
	}
}
