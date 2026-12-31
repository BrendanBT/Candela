package dev.candela.weather;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * The two keyframes on the GPU, two RGBA8 textures each. Keyframe 0 is the one being left, 1 the one being approached.
 * Render thread only.
 */
public final class WeatherTexture {
	private static final int KEYFRAMES = 2;
	private static final int LAYERS = 2;

	private static final GpuTexture[][] textures = new GpuTexture[KEYFRAMES][LAYERS];
	private static final GpuTextureView[][] views = new GpuTextureView[KEYFRAMES][LAYERS];
	private static final WeatherMap[] held = new WeatherMap[KEYFRAMES];

	private WeatherTexture() {
	}

	/** Uploads whatever differs from what the textures hold. */
	static void update(WeatherMap from, WeatherMap to) {
		// The old target becomes the new source: swap instead of uploading it again.
		if (held[0] != from && held[1] == from) swap();
		upload(0, from);
		upload(1, to);
	}

	/** Null until the first keyframe. */
	public static @Nullable GpuTextureView view(int keyframe, int layer) {
		return views[keyframe][layer];
	}

	/** The map a keyframe holds, for its origin and time. */
	public static @Nullable WeatherMap map(int keyframe) {
		return held[keyframe];
	}

	static void clear() {
		for (int keyframe = 0; keyframe < KEYFRAMES; keyframe++) {
			held[keyframe] = null;
			for (int layer = 0; layer < LAYERS; layer++) {
				if (textures[keyframe][layer] == null) continue;
				views[keyframe][layer].close();
				textures[keyframe][layer].close();
				views[keyframe][layer] = null;
				textures[keyframe][layer] = null;
			}
		}
	}

	private static void swap() {
		GpuTexture[] texture = textures[0].clone();
		GpuTextureView[] view = views[0].clone();
		System.arraycopy(textures[1], 0, textures[0], 0, LAYERS);
		System.arraycopy(views[1], 0, views[0], 0, LAYERS);
		System.arraycopy(texture, 0, textures[1], 0, LAYERS);
		System.arraycopy(view, 0, views[1], 0, LAYERS);
		WeatherMap map = held[0];
		held[0] = held[1];
		held[1] = map;
	}

	private static void upload(int keyframe, WeatherMap map) {
		if (held[keyframe] == map) return;
		for (int layer = 0; layer < LAYERS; layer++) {
			if (textures[keyframe][layer] == null) {
				textures[keyframe][layer] = RenderSystem.getDevice().createTexture("Candela weather " + keyframe + "." + layer,
					GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, WeatherMap.SIDE, WeatherMap.SIDE, 1, 1);
				views[keyframe][layer] = RenderSystem.getDevice().createTextureView(textures[keyframe][layer]);
			}
			byte[] bytes = map.bytes(layer);
			ByteBuffer pixels = MemoryUtil.memAlloc(bytes.length);
			try {
				pixels.put(bytes).flip();
				RenderSystem.getDevice().createCommandEncoder().writeToTexture(textures[keyframe][layer], pixels, 0, 0, 0, 0, WeatherMap.SIDE, WeatherMap.SIDE);
			} finally {
				MemoryUtil.memFree(pixels);
			}
		}
		held[keyframe] = map;
	}
}
