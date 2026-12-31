package dev.candela.weather.cloud;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * The clouds' own depth, for the lighting to leave cloud pixels alone. The game's cloud target has it with improved
 * transparency; otherwise the clouds are in the main depth with the terrain, and are drawn again here, depth only.
 * Render thread only.
 */
public final class CloudDepth {
	private static @Nullable RenderTarget game;
	private static @Nullable GpuTextureView own, none;
	private static @Nullable GpuBufferSlice projection;
	private static final Matrix4f modelView = new Matrix4f();
	private static boolean drawn;

	private CloudDepth() {
	}

	/** The game's separate cloud target, or null without one. */
	public static void gameTarget(@Nullable RenderTarget clouds) {
		game = clouds;
	}

	/** Keeps the matrices of the draw that just happened. */
	static void drawn() {
		projection = RenderSystem.getProjectionMatrixBuffer();
		modelView.set(RenderSystem.getModelViewMatrixCopy());
		drawn = true;
	}

	/** Cloud depth at the main target's size, or a 1x1 texture when there is none. Call outside any render pass, once a frame. */
	public static GpuTextureView view(RenderTarget main) {
		boolean again = drawn;
		drawn = false;
		if (game != null) return game.getDepthTextureView();
		if (!again || projection == null) {
			if (none == null) none = texture(1, 1);
			return none;
		}
		if (own == null || own.texture().getWidth(0) != main.width || own.texture().getHeight(0) != main.height) {
			close(own);
			own = texture(main.width, main.height);
		}
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		encoder.clearDepthTexture(own.texture(), 0.0);
		try (RenderPass pass = encoder.createRenderPass(() -> "Candela cloud depth", RenderPassLayouts.DEPTH_ONLY, own)) {
			Clouds.drawDepth(pass, projection, modelView);
		}
		return own;
	}

	static void release() {
		close(own);
		own = null;
		drawn = false;
	}

	private static GpuTextureView texture(int width, int height) {
		var device = RenderSystem.getDevice();
		GpuTextureView view = device.createTextureView(device.createTexture("Candela cloud depth",
			GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.D32_FLOAT,
			width, height, 1, 1));
		device.createCommandEncoder().clearDepthTexture(view.texture(), 0.0);
		return view;
	}

	private static void close(@Nullable GpuTextureView view) {
		if (view == null) return;
		view.close();
		view.texture().close();
	}
}
