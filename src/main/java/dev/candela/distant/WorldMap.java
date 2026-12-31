package dev.candela.distant;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import dev.candela.Candela;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** The map on the loading screen of a new world: every chunk appears as soon as it has been generated. */
public final class WorldMap {
	private static final Identifier TEXTURE = Candela.id("world_map");
	private static final int REGIONS = 18;
	private static final int REGION_PIXELS = FarRegion.CELLS / 2;
	private static final int SIZE = REGIONS * REGION_PIXELS;
	private static final int BLOCKS_PER_PIXEL = FarRegion.BLOCKS / REGION_PIXELS;
	/** Regions redrawn per client tick, so the server thread keeps the processor to itself. */
	private static final int REGIONS_PER_TICK = 2;
	private static final Vector4f EMPTY = new Vector4f(0.05F, 0.06F, 0.08F, 1.0F);

	private static @Nullable WorldMap current;

	private final WorldGenerator.Progress progress;
	private final TextureResources texture;
	private final int firstX;
	private final int firstZ;
	private final Map<FarRegion, Integer> drawn = new HashMap<>();
	private float view = 160.0F;

	private WorldMap(WorldGenerator.Progress progress) {
		this.progress = progress;
		this.firstX = Math.floorDiv(progress.center.x(), 16) - REGIONS / 2;
		this.firstZ = Math.floorDiv(progress.center.z(), 16) - REGIONS / 2;
		GpuTexture pixels = RenderSystem.getDevice().createTexture("Candela world map",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, SIZE, SIZE, 1, 1);
		RenderSystem.getDevice().createCommandEncoder().clearColorTexture(pixels, EMPTY);
		this.texture = new TextureResources(pixels, RenderSystem.getDevice().createTextureView(pixels), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
		Minecraft.getInstance().getTextureManager().registerProvider(TEXTURE, new ExternalTextureProvider(this.texture));
	}

	/** Follows the generator. Returns whether the map should be on screen. */
	public static boolean tick() {
		WorldGenerator.Progress progress = WorldGenerator.progress();
		if (current != null && current.progress != progress) {
			Minecraft.getInstance().getTextureManager().release(TEXTURE);
			current.texture.close();
			current = null;
		}
		if (progress == null) {
			return false;
		}
		if (current == null) {
			current = new WorldMap(progress);
		}
		current.update();
		return true;
	}

	private void update() {
		int budget = REGIONS_PER_TICK;
		for (FarRegion region : this.progress.store.regions()) {
			int x = region.x - this.firstX;
			int z = region.z - this.firstZ;
			int version = region.version();
			if (x < 0 || z < 0 || x >= REGIONS || z >= REGIONS || this.drawn.getOrDefault(region, 0) == version) {
				continue;
			}
			this.drawn.put(region, version);
			this.draw(region, x * REGION_PIXELS, z * REGION_PIXELS);
			if (--budget == 0) {
				break;
			}
		}
		// Zooms out as the finished area grows.
		float wanted = Math.min((this.progress.finishedRadius + 2) * 16.0F, SIZE * BLOCKS_PER_PIXEL / 2.0F - FarRegion.BLOCKS);
		this.view += (Math.max(wanted, 160.0F) - this.view) * 0.05F;
	}

	private void draw(FarRegion region, int left, int top) {
		ByteBuffer pixels = MemoryUtil.memAlloc(REGION_PIXELS * REGION_PIXELS * 4);
		try {
			for (int z = 0; z < REGION_PIXELS; z++) {
				for (int x = 0; x < REGION_PIXELS; x++) {
					long cell = region.cell(1, x, z);
					int height = FarRegion.height(cell);
					if (height == FarRegion.NO_HEIGHT) {
						pixels.putInt(0xFF000000 | 0x140F0D);
						continue;
					}
					// Slopes facing the top left are lit, like on paper maps.
					long corner = region.cell(1, Math.max(x - 1, 0), Math.max(z - 1, 0));
					int before = FarRegion.height(corner) == FarRegion.NO_HEIGHT ? height : FarRegion.height(corner);
					float light = 1.0F + Math.clamp((height - before) / (float) FarRegion.HEIGHT_SCALE * 0.07F, -0.35F, 0.35F);
					int color = FarRegion.color(cell);
					pixels.putInt(0xFF000000 | shade(color, light) << 16 | shade(color >> 8, light) << 8 | shade(color >> 16, light));
				}
			}
			pixels.flip();
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(this.texture.texture(), pixels, 0, 0, left, top, REGION_PIXELS, REGION_PIXELS);
		} finally {
			MemoryUtil.memFree(pixels);
		}
	}

	private static int shade(int channel, float light) {
		return Math.min((int) ((channel & 255) * light), 255);
	}

	public static void extract(GuiGraphicsExtractor graphics, Font font, int width, int height) {
		if (current != null) {
			current.extractMap(graphics, font, width, height);
		}
	}

	private void extractMap(GuiGraphicsExtractor graphics, Font font, int width, int height) {
		int centerX = width / 2;
		// Leaves room for two lines of text above and the bar and button below.
		int side = Math.max(Math.min(width - 20, height - 86), 32);
		int left = centerX - side / 2;
		int top = 32;

		graphics.centeredText(font, Component.translatable("candela.world.title"), centerX, 8, -1);
		long secondsLeft = Math.max((this.progress.deadline - Util.getNanos()) / 1_000_000_000L, 0L);
		graphics.centeredText(font, Component.translatable("candela.world.progress", String.format("%,d", this.progress.done),
			String.format("%d:%02d", secondsLeft / 60L, secondsLeft % 60L)), centerX, 19, 0xFFB8C4D0);

		graphics.outline(left - 1, top - 1, side + 2, side + 2, 0xFF3A4654);
		float middleX = (this.progress.center.x() - this.firstX * 16 + 0.5F) * 16.0F / BLOCKS_PER_PIXEL;
		float middleZ = (this.progress.center.z() - this.firstZ * 16 + 0.5F) * 16.0F / BLOCKS_PER_PIXEL;
		int half = Mth.ceil(this.view / BLOCKS_PER_PIXEL);
		graphics.blit(GuiPipeline.TEXTURED, TEXTURE, left, top, middleX - half, middleZ - half, side, side, 2 * half, 2 * half, SIZE, SIZE);
		int markX = centerX;
		int markY = top + side / 2;
		graphics.fill(markX - 2, markY - 2, markX + 2, markY + 2, 0xFF000000);
		graphics.fill(markX - 1, markY - 1, markX + 1, markY + 1, 0xFFFF4040);

		float byTime = (Util.getNanos() - this.progress.start) / (float) (this.progress.deadline - this.progress.start);
		float byChunks = this.progress.done / (float) this.progress.total;
		int barTop = top + side + 6;
		graphics.fill(left, barTop, left + side, barTop + 3, 0xFF1C232B);
		graphics.fill(left, barTop, left + Math.round(side * Math.clamp(Math.max(byTime, byChunks), 0.0F, 1.0F)), barTop + 3, 0xFF6FBF73);
	}
}
