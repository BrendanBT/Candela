package dev.candela.weather.rain;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Settings;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherMap;
import dev.candela.weather.cloud.Clouds;
import java.nio.ByteBuffer;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

/**
 * Which places have rain above them: a filled cell of the low cloud deck with precipitation. 64 by 64 cells of two
 * blocks, each keeping its texel while the camera moves, and easing over half a second so a growing cloud never pops.
 * All ones without local weather or our clouds.
 */
final class RainMask {
	private static final int SIZE = 64, CELL = 2;
	private static final float[] CELLS = new float[SIZE * SIZE * 4];
	private static final long[] HELD = new long[SIZE * SIZE];
	private static double last;
	private static GpuTexture texture;
	private static GpuTextureView view;

	static {
		Arrays.fill(HELD, Long.MIN_VALUE);
	}

	private RainMask() {
	}

	static void update(ClientLevel level, Vec3 eye) {
		double time = level.getGameTime() + (double) Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		float ease = (float) Math.clamp((time - last) / 10, 0, 1);
		last = time;
		var from = LocalWeather.from();
		var to = LocalWeather.to();
		boolean clouds = Settings.simulated() && !Double.isNaN(Clouds.lowBase()) && from != null && to != null;
		int x0 = Math.floorDiv((int) Math.floor(eye.x), CELL) - SIZE / 2, z0 = Math.floorDiv((int) Math.floor(eye.z), CELL) - SIZE / 2;
		boolean changed = texture == null;
		for (int j = 0; j < SIZE; j++) {
			int cz = z0 + Math.floorMod(j - z0, SIZE);
			for (int i = 0; i < SIZE; i++) {
				int cx = x0 + Math.floorMod(i - x0, SIZE);
				float target = 1;
				if (clouds) {
					double x = (cx + 0.5) * CELL, z = (cz + 0.5) * CELL;
					target = 0;
					if (Clouds.lowFilled(x, z, time)) {
						float wet = WeatherMap.blend(from, to, time, WeatherMap.PRECIPITATION, x, z);
						if (wet > 0.1F) target = Math.clamp(wet, 0.35F, 1);
					}
				}
				int cell = j * SIZE + i;
				long key = (long) cx << 32 | cz & 0xFFFFFFFFL;
				float value = CELLS[cell * 4];
				float next = HELD[cell] != key || !clouds || Math.abs(target - value) < 0.01F ? target : value + (target - value) * ease;
				HELD[cell] = key;
				if (next != value) {
					CELLS[cell * 4] = next;
					changed = true;
				}
			}
		}
		if (changed) upload();
	}

	private static void upload() {
		var device = RenderSystem.getDevice();
		if (texture == null) {
			texture = device.createTexture("Candela rain mask", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
				GpuFormat.RGBA32_FLOAT, SIZE, SIZE, 1, 1);
			view = device.createTextureView(texture);
		}
		ByteBuffer pixels = MemoryUtil.memAlloc(CELLS.length * Float.BYTES);
		try {
			pixels.asFloatBuffer().put(CELLS);
			device.createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, SIZE, SIZE);
		} finally {
			MemoryUtil.memFree(pixels);
		}
	}

	static GpuTextureView view() {
		return view;
	}
}
