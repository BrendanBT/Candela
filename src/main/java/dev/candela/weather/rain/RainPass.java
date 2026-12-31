package dev.candela.weather.rain;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.render.GpuTimer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.phys.Vec3;

/** Falling drops, flakes and splashes, drawn over the lit picture after water. Positions are a function of time, on the GPU. */
public final class RainPass {
	public static final GpuTimer TIME = new GpuTimer();
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/rain"))
		.withVertexShader(Candela.id("core/rain"))
		.withFragmentShader(Candela.id("core/rain"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("Rain", UniformType.UNIFORM_BUFFER)
			.withUniform("CoverSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("MaskSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withCull(false)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.build();
	private static MappableRingBuffer ubo;

	private RainPass() {
	}

	/** Underwater and outside the overworld there is nothing to draw. */
	public static void draw(RenderTarget target, GpuTextureView lit, RenderPassLayout layout, GpuBuffer lighting, GpuTextureView waterDepth,
			ClientLevel level, Vec3 eye, boolean dry) {
		Rain.quads = 0;
		if (!Rain.active() || !dry || level.getRainLevel(1) <= 0) return;
		CoverMap.update(level, (int) Math.floor(eye.x), (int) Math.floor(eye.z));
		RainMask.update(level, eye);
		if (ubo == null) ubo = new MappableRingBuffer(() -> "Candela rain", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, RainUniforms.SIZE);
		ubo.rotate();
		int quads;
		try (GpuBufferSlice.MappedView view = ubo.currentBuffer().map(false, true)) {
			quads = RainUniforms.write(Std140Builder.intoBuffer(view.data()), level, eye, target.width, target.height);
		}
		if (quads == 0) return;
		Rain.quads = quads;
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		// Below High nothing reads it, but a declared sampler must be given something.
		GpuTextureView scene = Feature.RAIN.level() >= 3 ? RainScene.copy(lit) : CoverMap.view();
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Candela rain", layout, lit)) {
			TIME.begin(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("Rain", ubo.currentBuffer());
			pass.setUniform("CoverSampler", CoverMap.view(), nearest);
			pass.setUniform("MaskSampler", RainMask.view(), nearest);
			pass.setUniform("SceneSampler", scene, nearest);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("WaterDepthSampler", waterDepth, nearest);
			pass.draw(6 * quads, 1, 0, 0);
			TIME.end(pass);
		}
	}
}
