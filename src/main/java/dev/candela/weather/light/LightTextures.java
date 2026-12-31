package dev.candela.weather.light;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;

/** One atlas texture a slot, its levels as tiles, written level by level. */
final class LightTextures implements LightBuilds.Upload, AutoCloseable {
	private final LightGrid grid;
	private final GpuTexture[] textures = new GpuTexture[LightFrames.SLOTS];
	private final GpuTextureView[] views = new GpuTextureView[LightFrames.SLOTS];

	LightTextures(LightGrid grid) {
		this.grid = grid;
		ByteBuffer empty = MemoryUtil.memCalloc(grid.width() * grid.height() * LightGrid.BYTES);
		try {
			for (int slot = 0; slot < textures.length; slot++) {
				textures[slot] = RenderSystem.getDevice().createTexture("Candela cloud light " + slot,
					GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, grid.width(),
					grid.height(), 1, 1);
				views[slot] = RenderSystem.getDevice().createTextureView(textures[slot]);
				RenderSystem.getDevice().createCommandEncoder().writeToTexture(textures[slot], empty, 0, 0, 0, 0, grid.width(),
					grid.height());
			}
		} finally {
			MemoryUtil.memFree(empty);
		}
	}

	LightGrid grid() {
		return grid;
	}

	GpuTextureView view(int slot) {
		return views[slot];
	}

	@Override
	public void level(int slot, LightVolume from, int level) {
		ByteBuffer pixels = from.texels().slice(level * grid.slice(), grid.slice());
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(textures[slot], pixels, 0, 0,
			level % grid.tiles() * grid.side(), level / grid.tiles() * grid.side(), grid.side(), grid.side());
	}

	@Override
	public void close() {
		for (int slot = 0; slot < textures.length; slot++) {
			views[slot].close();
			textures[slot].close();
		}
	}
}
