package dev.candela.weather.rain;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;

/** The lit picture as it was before the rain, for drops to bend. Only High and Extreme take it. */
final class RainScene {
	private static GpuTexture texture;
	private static GpuTextureView view;

	private RainScene() {
	}

	static GpuTextureView copy(GpuTextureView lit) {
		GpuTexture from = lit.texture();
		int width = from.getWidth(0), height = from.getHeight(0);
		var device = RenderSystem.getDevice();
		if (texture == null || texture.getWidth(0) != width || texture.getHeight(0) != height || texture.getFormat() != from.getFormat()) {
			if (texture != null) {
				view.close();
				texture.close();
			}
			texture = device.createTexture("Candela rain scene", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
				from.getFormat(), width, height, 1, 1);
			view = device.createTextureView(texture);
		}
		device.createCommandEncoder().copyTextureToTexture(from, texture, 0, 0, 0, 0, 0, width, height);
		return view;
	}
}
