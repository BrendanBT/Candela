package dev.candela.material;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.distant.BlockPalette;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * LabPBR normal (_n) and specular (_s) textures laid out exactly like the game's block atlas, so the same texture
 * coordinates work in all three. Blocks without material textures get a flat, dull default.
 */
public final class MaterialAtlas {
	private static final int MAX_MIP = 4;
	private static final Vector4f FLAT_NORMAL = new Vector4f(128.0F / 255.0F, 128.0F / 255.0F, 1.0F, 1.0F);
	// Alpha is glow. JOML's empty constructor would set it to 1.
	private static final Vector4f DULL = new Vector4f(0.0F, 0.0F, 0.0F, 0.0F);

	private static @Nullable MaterialAtlas current;

	private final GpuTexture normal;
	private final GpuTexture specular;
	private final GpuTextureView normalView;
	private final GpuTextureView specularView;
	private final @Nullable GpuTextureView heightBounds;
	private final int mips;
	private final int materials;

	private record Loaded(TextureAtlasSprite sprite, int @Nullable [] normal, int @Nullable [] specular) {
		boolean hasRelief() {
			if (normal != null) {
				int first = normal[0] >>> 24;
				for (int pixel : normal) {
					if (pixel >>> 24 != first) {
						return true;
					}
				}
			}
			return false;
		}
	}

	private MaterialAtlas(int width, int height, int mips, List<Loaded> sprites) {
		this.mips = mips;
		this.materials = sprites.size();
		this.normal = texture("normal", width, height, mips);
		this.specular = texture("specular", width, height, mips);
		this.normalView = RenderSystem.getDevice().createTextureView(this.normal);
		this.specularView = RenderSystem.getDevice().createTextureView(this.specular);
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		encoder.clearColorTexture(this.normal, FLAT_NORMAL);
		encoder.clearColorTexture(this.specular, DULL);
		this.heightBounds = bounds(encoder, width, height, sprites.stream().filter(Loaded::hasRelief).toList());
		for (Loaded loaded : sprites) {
			if (loaded.normal != null) {
				upload(encoder, this.normal, loaded.sprite, loaded.normal, width, height, mips);
			}
			if (loaded.specular != null) {
				upload(encoder, this.specular, loaded.sprite, loaded.specular, width, height, mips);
			}
		}
	}

	/** One rectangle per 8x8 atlas tile. Keep displaced UVs inside the sprite, even for non-square packs. */
	private static @Nullable GpuTextureView bounds(CommandEncoder encoder, int width, int height, List<Loaded> relief) {
		if (relief.isEmpty()) {
			return null;
		}
		int columns = (width + 7) / 8;
		int rows = (height + 7) / 8;
		ByteBuffer data = MemoryUtil.memCalloc(columns * rows * 8);
		try {
			for (Loaded loaded : relief) {
				TextureAtlasSprite sprite = loaded.sprite;
				int left = Math.round(sprite.getU0() * width);
				int top = Math.round(sprite.getV0() * height);
				int right = left + sprite.contents().width();
				int bottom = top + sprite.contents().height();
				for (int y = top / 8; y * 8 < bottom; y++) {
					for (int x = left / 8; x * 8 < right; x++) {
						int at = (y * columns + x) * 8;
						data.putShort(at, (short) left).putShort(at + 2, (short) top).putShort(at + 4, (short) right).putShort(at + 6, (short) bottom);
					}
				}
			}
			GpuTexture texture = RenderSystem.getDevice().createTexture("Candela height bounds", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
				GpuFormat.RGBA16_UNORM, columns, rows, 1, 1);
			encoder.writeToTexture(texture, data, 0, 0, 0, 0, columns, rows);
			return RenderSystem.getDevice().createTextureView(texture);
		} finally {
			MemoryUtil.memFree(data);
		}
	}

	public @Nullable GpuTextureView heightBounds() {
		return heightBounds;
	}

	private static GpuTexture texture(String name, int width, int height, int mips) {
		return RenderSystem.getDevice().createTexture("Candela " + name + " atlas",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, width, height, 1, mips + 1);
	}

	/** Null until the block atlas has loaded once. */
	public static @Nullable MaterialAtlas current() {
		return current;
	}

	public GpuTextureView normal() {
		return this.normalView;
	}

	public GpuTextureView specular() {
		return this.specularView;
	}

	public int mips() {
		return this.mips;
	}

	/** How many block textures came with material data. */
	public int materials() {
		return this.materials;
	}

	public static void rebuild(Collection<TextureAtlasSprite> sprites, int width, int height, int mipLevel) {
		BlockPalette.clear();
		long start = System.nanoTime();
		ResourceManager resources = Minecraft.getInstance().getResourceManager();
		List<Loaded> loaded = sprites.parallelStream()
			.map(sprite -> new Loaded(sprite, load(resources, sprite, "_n", false), load(resources, sprite, "_s", true)))
			.filter(sprite -> sprite.normal != null || sprite.specular != null)
			.toList();
		if (current != null) {
			if (current.heightBounds != null) {
				current.heightBounds.close();
				current.heightBounds.texture().close();
			}
			current.normalView.close();
			current.specularView.close();
			current.normal.close();
			current.specular.close();
			current = null;
		}
		try {
			current = new MaterialAtlas(width, height, Math.min(mipLevel, MAX_MIP), loaded);
		} catch (RuntimeException e) {
			// This runs inside the game's own texture loading, which must not fail because of us.
			Candela.LOGGER.error("Could not create PBR material textures, continuing without PBR", e);
			return;
		}
		Candela.LOGGER.info("Loaded PBR materials for {} of {} block textures in {} ms", loaded.size(), sprites.size(), (System.nanoTime() - start) / 1_000_000L);
	}

	/** Pixels as ABGR ints, scaled to the size of the sprite. Animated textures use their first frame. */
	private static int @Nullable [] load(ResourceManager resources, TextureAtlasSprite sprite, String suffix, boolean specular) {
		Identifier name = sprite.contents().name();
		Optional<Resource> resource = resources.getResource(name.withPath(path -> "textures/" + path + suffix + ".png"));
		if (resource.isEmpty()) {
			return null;
		}
		try (InputStream in = resource.get().open(); NativeImage image = NativeImage.read(in)) {
			int width = sprite.contents().width();
			int height = sprite.contents().height();
			int frameHeight = Math.min(image.getHeight(), Math.max(1, image.getWidth() * height / width));
			int[] source = image.getPixelsABGR();
			int[] pixels = new int[width * height];
			for (int y = 0; y < height; y++) {
				for (int x = 0; x < width; x++) {
					int pixel = source[y * frameHeight / height * image.getWidth() + x * image.getWidth() / width];
					// LabPBR uses 255 for "not emissive". Store it as 0 so smaller mip levels can be averaged.
					pixels[y * width + x] = specular && pixel >>> 24 == 255 ? pixel & 0xFFFFFF : pixel;
				}
			}
			return pixels;
		} catch (IOException | RuntimeException e) {
			Candela.LOGGER.warn("Skipping unreadable material texture {}{}", name, suffix, e);
			return null;
		}
	}

	private static void upload(CommandEncoder encoder, GpuTexture target, TextureAtlasSprite sprite, int[] pixels, int atlasWidth, int atlasHeight, int mips) {
		int width = sprite.contents().width();
		int height = sprite.contents().height();
		int padX = Math.round(sprite.getU0() * atlasWidth) - sprite.getX();
		int padY = Math.round(sprite.getV0() * atlasHeight) - sprite.getY();
		int fullWidth = width + 2 * padX;
		int fullHeight = height + 2 * padY;
		int[] level = new int[fullWidth * fullHeight];
		for (int y = 0; y < fullHeight; y++) {
			for (int x = 0; x < fullWidth; x++) {
				// Repeat the edge into the padding, as the game does for its own atlas.
				level[y * fullWidth + x] = pixels[Math.clamp(y - padY, 0, height - 1) * width + Math.clamp(x - padX, 0, width - 1)];
			}
		}

		ByteBuffer buffer = MemoryUtil.memAlloc(level.length * 4);
		try {
			for (int mip = 0; mip <= mips && fullWidth > 0 && fullHeight > 0; mip++) {
				buffer.clear();
				buffer.asIntBuffer().put(level, 0, fullWidth * fullHeight);
				buffer.limit(fullWidth * fullHeight * 4);
				encoder.writeToTexture(target, buffer, mip, 0, sprite.getX() >> mip, sprite.getY() >> mip, fullWidth, fullHeight);
				level = halve(level, fullWidth, fullHeight);
				fullWidth >>= 1;
				fullHeight >>= 1;
			}
		} finally {
			MemoryUtil.memFree(buffer);
		}
	}

	private static int[] halve(int[] pixels, int width, int height) {
		int[] out = new int[(width >> 1) * (height >> 1)];
		for (int y = 0; y < height >> 1; y++) {
			for (int x = 0; x < width >> 1; x++) {
				int i = 2 * y * width + 2 * x;
				int a = pixels[i];
				int b = pixels[i + 1];
				int c = pixels[i + width];
				int d = pixels[i + width + 1];
				int value = 0;
				for (int shift = 0; shift < 32; shift += 8) {
					value |= ((a >>> shift & 255) + (b >>> shift & 255) + (c >>> shift & 255) + (d >>> shift & 255) + 2 >> 2) << shift;
				}
				out[y * (width >> 1) + x] = value;
			}
		}
		return out;
	}
}
