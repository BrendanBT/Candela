package dev.candela.weather.wind;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * A small table over the block atlas, one texel per cell: red is the class, green and blue the weights at the sprite's
 * bottom and top. The cell is the largest one that every listed sprite's edges fall on, whatever its size.
 */
public final class SwayAtlas {
	private static @Nullable GpuTexture texture;
	private static @Nullable GpuTextureView view;

	private record Placed(SwayNames.Entry entry, int left, int top, int width, int height) {
	}

	private SwayAtlas() {
	}

	/** Called when the block atlas is uploaded, which is outside any render pass. */
	public static void rebuild(Collection<TextureAtlasSprite> sprites, int atlasWidth, int atlasHeight) {
		List<Placed> placed = new ArrayList<>();
		int cell = gcd(atlasWidth, atlasHeight);
		for (TextureAtlasSprite sprite : sprites) {
			SwayNames.Entry entry = SwayNames.of(sprite.contents().name());
			if (entry == null) continue;
			Placed p = new Placed(entry, Math.round(sprite.getU0() * atlasWidth), Math.round(sprite.getV0() * atlasHeight),
				sprite.contents().width(), sprite.contents().height());
			cell = gcd(gcd(gcd(cell, p.left), gcd(p.top, p.width)), p.height);
			placed.add(p);
		}
		int columns = atlasWidth / cell;
		int rows = atlasHeight / cell;
		ByteBuffer data = MemoryUtil.memCalloc(columns * rows * 4);
		try {
			for (Placed p : placed) {
				for (int y = p.top / cell; y < (p.top + p.height) / cell; y++) {
					for (int x = p.left / cell; x < (p.left + p.width) / cell; x++) {
						int at = (y * columns + x) * 4;
						data.put(at, (byte) p.entry.type()).put(at + 1, (byte) Math.round(p.entry.bottom() * 255.0F))
							.put(at + 2, (byte) Math.round(p.entry.top() * 255.0F));
					}
				}
			}
			close();
			texture = RenderSystem.getDevice().createTexture("Candela sway table", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
				GpuFormat.RGBA8_UNORM, columns, rows, 1, 1);
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data, 0, 0, 0, 0, columns, rows);
			view = RenderSystem.getDevice().createTextureView(texture);
		} finally {
			MemoryUtil.memFree(data);
		}
		Candela.LOGGER.info("Sway table: {} sprites, {}x{} cells of {} px", placed.size(), columns, rows, cell);
	}

	private static int gcd(int a, int b) {
		while (b != 0) {
			int rest = a % b;
			a = b;
			b = rest;
		}
		return a;
	}

	private static void close() {
		if (view != null) view.close();
		if (texture != null) texture.close();
		view = null;
		texture = null;
	}

	static @Nullable GpuTextureView view() {
		return view;
	}
}
