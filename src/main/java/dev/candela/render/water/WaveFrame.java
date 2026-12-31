package dev.candela.render.water;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.candela.render.WaveWind;
import dev.candela.weather.rain.RainState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/** The {@code Surf} block of include/surf.glsl, written once a frame. */
final class WaveFrame {
	private static final int BOATS = 8;
	private static final int SIZE = size();
	private static @Nullable MappableRingBuffer ubo;
	/** Camera relative x and z of the boats last written. */
	static float[] boats = {};

	private WaveFrame() {
	}

	private static int size() {
		Std140SizeCalculator size = new Std140SizeCalculator().putMat4f().putVec4().putVec4().putVec4().putVec4();
		for (int i = 0; i < BOATS / 2 + 3 + SeaWaves.MOST; i++) size.putVec4();
		return size.get();
	}

	static GpuBuffer write(ClientLevel level, Vec3 eye, Matrix4fc worldToClip, int quality) {
		if (ubo == null) ubo = new MappableRingBuffer(() -> "Candela surf", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		boats = boats(level, eye);
		ubo.rotate();
		try (var map = ubo.currentBuffer().map(false, true)) {
			Std140Builder out = Std140Builder.intoBuffer(map.data());
			out.putMat4f(new Matrix4f(worldToClip))
				.putVec4((float) (ShoreField.originX() - eye.x), (float) (ShoreField.originZ() - eye.z), ShoreSurvey.SIDE, ShoreField.ready() ? 1 : 0)
				.putVec4((float) mod(eye.x), (float) mod(eye.z), (float) eye.y, WaveWind.clock())
				.putVec4((float) Math.cos(WaveWind.angle()), (float) Math.sin(WaveWind.angle()), WaveWind.sea(), quality)
				.putVec4(rain(level), daylight(level), (float) (System.nanoTime() / 1_000_000L % 3_600_000L) / 1000.0F, 0.0F);
			for (int i = 0; i < boats.length; i += 4) out.putVec4(boats[i], boats[i + 1], boats[i + 2], boats[i + 3]);
			sea(out);
		}
		return ubo.currentBuffer();
	}

	private static void sea(Std140Builder out) {
		SeaWaves waves = SeaSurface.WAVES;
		int[] end = waves.end;
		out.putVec4((float) SeaSurface.windHeight(), (float) SeaSurface.swellHeight(), 0.0F, (float) SeaSurface.crest())
			.putVec4(0.0F, 0.0F, 0.0F, 0.0F)
			.putVec4(end[0], end[1], end[2], 0.0F);
		for (int i = 0; i < SeaWaves.MOST; i++) {
			// Beyond the end lie waves of earlier frames, which nothing reads.
			out.putVec4((float) waves.kx[i], (float) waves.kz[i], (float) waves.phase[i], (float) waves.a[i]);
		}
	}

	/** Camera relative x and z of the nearest boats, as smooth as they are drawn; unused places are far away. */
	private static float[] boats(ClientLevel level, Vec3 eye) {
		float[] places = new float[BOATS * 2];
		java.util.Arrays.fill(places, 1.0e6F);
		int count = 0;
		for (Entity entity : level.entitiesForRendering()) {
			if (count >= BOATS || !(entity instanceof AbstractBoat)) continue;
			Vec3 place = entity.getPosition(Minecraft.getInstance().getDeltaTracker()
				.getGameTimeDeltaPartialTick(!level.tickRateManager().isEntityFrozen(entity))).subtract(eye);
			if (Math.max(Math.abs(place.x), Math.abs(place.z)) >= 80) continue;
			places[count * 2] = (float) place.x;
			places[count++ * 2 + 1] = (float) place.z;
		}
		return places;
	}

	/** How hard it rains, 0 to 1. */
	private static float rain(ClientLevel level) {
		if (!Double.isNaN(RainState.testStrength)) return (float) RainState.testStrength;
		return RainState.scale(level.getRainLevel(1), level.getThunderLevel(1), 1.0F, 0.5F, 0.0F);
	}

	private static float daylight(ClientLevel level) {
		long time = level.getOverworldClockTime() % 24000;
		double sun = Math.sin(time / 24000.0 * Math.PI * 2.0);
		return (float) Math.clamp(sun * 3.0 + 0.3, 0.08, 1.0);
	}

	private static double mod(double value) {
		return value - Math.floor(value / 4096.0) * 4096.0;
	}
}
