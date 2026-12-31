package dev.candela.particle;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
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
import dev.candela.rt.RayTracer;
import dev.candela.world.LightVolume;

/** Six vertices for every slot of the ring; the dead ones fold away in the vertex shader. */
final class DrawPass {
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/particle_state"))
		.withVertexShader(Candela.id("core/particle_state"))
		.withFragmentShader(Candela.id("core/particle_state"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("ParticleState", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("ShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("BlockSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("LightSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("RayLightSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("RayShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withCull(false)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.build();

	private DrawPass() {
	}

	static void draw(RenderTarget target, GpuTextureView lit, RenderPassLayout layout, GpuBuffer lighting, GpuTextureView shadows, LightVolume volume,
			GpuTextureView waterDepth, GpuTextureView state, int capacity) {
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GpuSampler linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela particle state", layout, lit)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("ParticleState", state, nearest);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("WaterDepthSampler", waterDepth, nearest);
			pass.setUniform("ShadowSampler", shadows, nearest);
			pass.setUniform("BlockSampler", volume.blocks(), nearest);
			pass.setUniform("LightSampler", volume.light(), nearest);
			pass.setUniform("RayLightSampler", RayTracer.light(), linear);
			pass.setUniform("RayShadowSampler", RayTracer.shadow(), linear);
			pass.draw(6 * capacity, 1, 0, 0);
		}
	}
}
