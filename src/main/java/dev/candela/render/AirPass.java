package dev.candela.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.weather.cloud.CloudShade;
import dev.candela.Candela;
import dev.candela.rt.RayTracer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Ambient occlusion and sunlit air at half resolution, a quarter of the pixels, followed by a small blur. */
final class AirPass {
	private static final GpuFormat FORMAT = GpuFormat.RGBA16_FLOAT;
	private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("Candela air", FORMAT);
	private static final GpuFormat BOUNCE_FORMAT = GpuFormat.RGBA16_FLOAT;
	private static final RenderPassLayout BOUNCE_LAYOUT = RenderPassLayout.simple("Candela bounce", BOUNCE_FORMAT);
	private static final RenderPipeline SAMPLE = pipeline("air", "ShadowSampler", "EntitySampler", "FogSampler", "ShaftSampler", "FarFieldSampler");
	private static final RenderPipeline BLUR = pipeline("air_blur", "AirSampler");
	private static final RenderPipeline LAMPS = pipeline("lamps", "BlockSampler", "SurfaceSampler");
	private static final RenderPipeline BOUNCE = pipeline("bounce", "BlockSampler", "LightSampler");

	final int width;
	final int height;
	private final GpuTexture[] textures = new GpuTexture[4];
	private final GpuTextureView[] views = new GpuTextureView[4];
	private FogGrid fog;

	AirPass(int width, int height) {
		this.width = width;
		this.height = height;
		for (int i = 0; i < textures.length; i++) {
			this.textures[i] = RenderSystem.getDevice().createTexture("Candela air " + i,
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT, i == 2 ? BOUNCE_FORMAT : FORMAT, width, height, 1, 1);
			this.views[i] = RenderSystem.getDevice().createTextureView(this.textures[i]);
		}
	}

	private static RenderPipeline pipeline(String name, String... inputs) {
		BindGroupLayout.Builder uniforms = BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		for (String input : inputs) {
			uniforms.withUniform(input, UniformType.COMBINED_IMAGE_SAMPLER);
		}
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/" + name))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Candela.id("core/" + name))
			.withBindGroupLayout(uniforms.build())
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(ColorTargetState.DEFAULT);
		if (name.equals("air")) builder.withBindGroupLayout(CloudShade.layout());
		return builder.build();
	}

	GpuTextureView result() {
		return this.views[1];
	}

	GpuTextureView lamps() {
		return this.views[3];
	}

	void drawLamps(RenderTarget target, GpuBuffer lighting, GpuTextureView blocks, GpuTextureView surface, GpuSampler nearest) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela local lights", LAYOUT, lamps())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(LAMPS, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("BlockSampler", blocks, nearest);
			pass.setUniform("SurfaceSampler", surface, nearest);
			pass.draw(3, 1, 0, 0);
		}
	}

	GpuTextureView bounce() {
		return this.views[2];
	}

	void updateFog(int quality, RenderTarget target, GpuBuffer lighting, GpuTextureView shadows, GpuTextureView entities,
			GpuTextureView light, GpuSampler nearest, ClientLevel level, Vec3 camera, Matrix4fc worldToClip, Vector3f sun) {
		if (fog != null && (quality != 4 || !fog.level.refersTo(level))) {
			fog.close();
			fog = null;
		}
		if (quality == 4) {
			if (fog == null) {
				fog = new FogGrid(level, target.width, target.height);
			}
			fog.draw(lighting, shadows, entities, light, nearest, camera, worldToClip, sun);
		}
	}

	void draw(RenderTarget target, GpuBuffer lighting, GpuTextureView shadows, GpuTextureView entities, GpuSampler nearest) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela air", LAYOUT, views[0])) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(SAMPLE, pass.activeSubpass()));
			CloudShade.bind(pass);
			pass.setUniform("Lighting", lighting);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("ShadowSampler", shadows, nearest);
			pass.setUniform("EntitySampler", entities, nearest);
			pass.setUniform("ShaftSampler", RayTracer.shafts(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.setUniform("FarFieldSampler", dev.candela.distant.FarTerrain.fieldView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
			pass.setUniform("FogSampler", fog == null ? views[2] : fog.result(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela air blur", LAYOUT, views[1])) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(BLUR, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("AirSampler", views[0], nearest);
			pass.draw(3, 1, 0, 0);
		}
	}

	/** Light from the volume. Only for rendering without PBR, where surfaces have no bumps it could show. */
	void drawBounce(RenderTarget target, GpuBuffer lighting, GpuTextureView blocks, GpuTextureView light, GpuSampler nearest) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela bounce", BOUNCE_LAYOUT, this.views[2])) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(BOUNCE, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("BlockSampler", blocks, nearest);
			pass.setUniform("LightSampler", light, nearest);
			pass.draw(3, 1, 0, 0);
		}
	}

	void close() {
		if (fog != null) {
			fog.close();
		}
		for (int i = 0; i < textures.length; i++) {
			this.views[i].close();
			this.textures[i].close();
		}
	}
}
