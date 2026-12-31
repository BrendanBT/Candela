package dev.candela.distant;

import com.mojang.blaze3d.platform.NativeImage;
import dev.candela.mixin.SpriteContentsAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The average colour of the top of each block, taken from the active resource packs. */
public final class BlockPalette {
	private static final int UNKNOWN = 0x808080;
	private static final Map<BlockState, Look> LOOKS = new ConcurrentHashMap<>();
	private static volatile float grassTintScale;

	private record Look(int color, int tintLayer) {
	}

	private BlockPalette() {
	}

	/** Call when resource packs change. */
	public static void clear() {
		LOOKS.clear();
		grassTintScale = 0.0F;
	}

	/** Multiplier so biome grass tints match stock short_grass texture brightness instead of grass_block_top. */
	public static float grassTintScale() {
		float scale = grassTintScale;
		if (scale > 0.0F) {
			return scale;
		}
		try {
			TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
			int avg = average(atlas.getSprite(Identifier.withDefaultNamespace("block/grass_block_top")).contents());
			float lum = ((avg >> 16 & 255) + (avg >> 8 & 255) + (avg & 255)) / (3.0F * 255.0F);
			scale = 1.0F / Math.max(lum, 0.1F);
		} catch (RuntimeException e) {
			scale = 1.65F;
		}
		grassTintScale = scale;
		return scale;
	}

	public static int color(BlockState state, BlockAndTintGetter level, BlockPos pos) {
		Look look = LOOKS.get(state);
		if (look == null) {
			try {
				look = look(state);
			} catch (RuntimeException e) {
				// Textures can be replaced by a resource reload while a worker thread is reading them.
				return UNKNOWN;
			}
			LOOKS.put(state, look);
		}
		if (look.tintLayer < 0) {
			return look.color;
		}
		BlockTintSource source = Minecraft.getInstance().getBlockColors().getTintSource(state, look.tintLayer);
		if (source == null) {
			return look.color;
		}
		// Fluids get their colour from the fluid renderer in the world, but the particle colour is the same one.
		int tint = state.getFluidState().isEmpty() ? source.colorInWorld(state, level, pos) : source.colorAsTerrainParticle(state, level, pos);
		int red = (look.color >> 16 & 255) * (tint >> 16 & 255) / 255;
		int green = (look.color >> 8 & 255) * (tint >> 8 & 255) / 255;
		int blue = (look.color & 255) * (tint & 255) / 255;
		return red << 16 | green << 8 | blue;
	}

	private static Look look(BlockState state) {
		BlockStateModelSet models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
		if (state.getFluidState().isEmpty()) {
			List<BlockStateModelPart> parts = new ArrayList<>();
			models.get(state).collectParts(RandomSource.create(42L), parts);
			for (BlockStateModelPart part : parts) {
				for (BakedQuad quad : part.getQuads(Direction.UP)) {
					return new Look(average(quad.materialInfo().sprite().contents()), quad.materialInfo().tintIndex());
				}
			}
			for (BlockStateModelPart part : parts) {
				for (BakedQuad quad : part.getQuads(null)) {
					if (quad.direction() == Direction.UP) {
						return new Look(average(quad.materialInfo().sprite().contents()), quad.materialInfo().tintIndex());
					}
				}
			}
		}
		return new Look(average(models.getParticleMaterial(state).sprite().contents()), state.getFluidState().isEmpty() ? -1 : 0);
	}

	private static int average(SpriteContents contents) {
		NativeImage image = ((SpriteContentsAccessor) contents).candela$image();
		long red = 0;
		long green = 0;
		long blue = 0;
		long weight = 0;
		for (int y = 0; y < contents.height(); y++) {
			for (int x = 0; x < contents.width(); x++) {
				int pixel = image.getPixel(x, y);
				int alpha = pixel >>> 24;
				red += (long) (pixel >> 16 & 255) * alpha;
				green += (long) (pixel >> 8 & 255) * alpha;
				blue += (long) (pixel & 255) * alpha;
				weight += alpha;
			}
		}
		return weight == 0L ? UNKNOWN : (int) (red / weight) << 16 | (int) (green / weight) << 8 | (int) (blue / weight);
	}
}
