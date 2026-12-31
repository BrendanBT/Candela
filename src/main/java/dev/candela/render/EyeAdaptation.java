package dev.candela.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.buffers.Std140Builder;
import dev.candela.Brightness;
import dev.candela.Candela;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import dev.candela.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;

/**
 * Slow eye adaptation underground. It follows only the daylight at the camera, so torches and views never make it
 * pump or flicker.
 */
final class EyeAdaptation {
	/** Stops gained with no daylight at all. */
	private static final float MOST = 1.5F;
	/** Seconds to cover about two thirds of a change. */
	private static final double PACE = 0.8;
	private static float stops;
	private static float gain = 1.0F;
	private static long last;
	private static boolean sightActive;
	private static GpuTexture copy;
	private static GpuTextureView copyView;

	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/adapt"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/adapt"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT).build();

	private EyeAdaptation() {
	}

	/** Moves towards what the daylight here asks for and returns the factor for dark colours. */
	static float update(int skyLight) {
		long now = System.nanoTime();
		double passed = Math.min(now - last, 1_000_000_000L) / 1.0E9;
		last = now;
		LocalPlayer player = Minecraft.getInstance().player;
		boolean blinded = player != null && (player.hasEffect(MobEffects.BLINDNESS) || player.hasEffect(MobEffects.DARKNESS));
		float wanted = Settings.eyeAdaptation && !blinded ? MOST * (1.0F - Math.clamp(skyLight / 12.0F, 0.0F, 1.0F)) : 0.0F;
		stops += (wanted - stops) * (float) (1.0 - Math.exp(-passed / PACE));
		if (!Settings.eyeAdaptation) stops = 0.0F;
		// HDR colours are linear, the others already went through the display curve.
		gain = (float) Math.pow(2.0, Settings.hdr ? stops : stops / 2.2F);
		return gain;
	}

	/** Brightness, blindness and darkness, for the same pass. */
	static void sight(Std140Builder out, CameraRenderState camera, boolean pathTraced) {
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		float darkness = player == null ? 0.0F : player.getEffectBlendFactor(MobEffects.DARKNESS, partial);
		boolean blind = player != null && (player.hasEffect(MobEffects.BLINDNESS) || darkness > 0.0F);
		float dim = 0.0F;
		if (darkness > 0.0F) {
			float pulse = minecraft.options.darknessEffectScale().get().floatValue();
			dim = Math.max(0.0F, Mth.cos((player.tickCount - partial) * Mth.PI * 0.025F) * 0.45F * darkness * pulse);
		}
		// As in the game, darkness takes the player's extra brightness away.
		float strength = Brightness.strength(minecraft.options.gamma().get()) * (1.0F - darkness);
		float start = blind ? camera.fogData.environmentalStart : 0.0F;
		float end = blind ? camera.fogData.environmentalEnd : 0.0F;
		sightActive = blind || dim > 0.0F || strength != 0.0F;
		// Path traced light has nothing of the lightmap in it, so it loses the full share. The shader reads the sign.
		out.putVec4(start, end, pathTraced ? -dim : dim, strength);
	}

	/** How bright a colour is when the lift has mostly faded out. */
	static float knee() {
		return Settings.hdr ? 0.008F : 0.11F;
	}

	static void draw(RenderTarget target, GpuTextureView lit, RenderPassLayout layout, GpuBuffer lighting, GpuTextureView depth, GpuTextureView water, GpuSampler nearest) {
		if (gain < 1.005F && !sightActive) return;
		GpuTexture source = lit.texture();
		if (copy == null || copy.getWidth(0) != target.width || copy.getHeight(0) != target.height || copy.getFormat() != source.getFormat()) {
			if (copy != null) {
				copyView.close();
				copy.close();
			}
			copy = RenderSystem.getDevice().createTexture("Candela adapt copy",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, source.getFormat(), target.width, target.height, 1, 1);
			copyView = RenderSystem.getDevice().createTextureView(copy);
		}
		RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(source, copy, 0, 0, 0, 0, 0, target.width, target.height);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela eye adaptation", layout, lit)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("SceneSampler", copyView, nearest);
			pass.setUniform("DepthSampler", depth, nearest);
			pass.setUniform("WaterDepthSampler", water, nearest);
			pass.draw(3, 1, 0, 0);
		}
	}
}
