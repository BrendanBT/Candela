package dev.candela.particle.base;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.render.GpuTimer;
import dev.candela.weather.local.LocalWindGpu;
import dev.candela.world.LightVolume;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** Draws the elements' specks as six vertices each, sorted by a depth texture of their own: whole specks first, then see-through ones. */
public final class ElementDraw {
	private static final Map<GpuFormat, RenderPassLayout> LAYOUTS = new EnumMap<>(GpuFormat.class);
	private static @Nullable GpuTexture depth;
	private static @Nullable GpuTextureView depthView;

	/** What all passes of a stage share. */
	private record Frame(RenderPassLayout layout, GpuTextureView lit, GpuBuffer lighting, GpuTextureView sceneDepth, GpuTextureView waterDepth,
			LightVolume volume, GpuTextureView sunShadow) {
	}

	private ElementDraw() {
	}

	static RenderPipeline pipeline(String id, ParticleElement element, boolean veil) {
		BindGroupLayout.Builder inputs = LocalWindGpu.add(BindGroupLayout.builder())
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("ElementView", UniformType.UNIFORM_BUFFER)
			.withUniform("ElementHead", UniformType.UNIFORM_BUFFER)
			.withUniform("ElementData", UniformType.UNIFORM_BUFFER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("SheetSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("GameSheet", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("BlockSheet", UniformType.COMBINED_IMAGE_SAMPLER);
		ElementLight.layout(inputs);
		element.layout(inputs);
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/particle_" + id + (veil ? "_veil" : "")))
			.withVertexShader(element.shader())
			.withFragmentShader(Candela.id("core/particle_quad"))
			.withBindGroupLayout(inputs.build())
			.withCull(false)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN, !veil))
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT));
		if (veil) builder.withShaderDefine("VEIL_PASS");
		return builder.build();
	}

	/** Twice a frame, outside any render pass. {@code waterDepth} is the scene's depth where there is no water to draw over. */
	public static void stage(ParticleElement.Stage stage, RenderTarget target, GpuTextureView lit, GpuBuffer lighting, GpuTextureView waterDepth,
			LightVolume volume, GpuTextureView sunShadow) {
		long start = System.nanoTime();
		boolean compile = Elements.testCompile && stage == ParticleElement.Stage.AFTER_WATER;
		if (compile || Elements.SLOTS.stream().anyMatch(slot -> draws(slot, stage))) {
			clearDepth(target);
			RenderPassLayout layout = LAYOUTS.computeIfAbsent(lit.texture().getFormat(),
				format -> RenderPassLayout.simple("Candela particle elements", format, GpuFormat.D32_FLOAT));
			Frame frame = new Frame(layout, lit, lighting, target.getDepthTextureView(), waterDepth, volume, sunShadow);
			if (compile) {
				Elements.testCompile = false;
				for (Elements.Slot slot : Elements.SLOTS) compile(slot, frame);
			}
			for (Elements.Slot slot : Elements.SLOTS) {
				if (draws(slot, stage)) draw(slot, false, frame);
			}
			for (Elements.Slot slot : Elements.SLOTS) {
				if (draws(slot, stage) && slot.veil < 1) draw(slot, true, frame);
			}
		}
		ElementCost.spend(System.nanoTime() - start);
	}

	private static boolean draws(Elements.Slot slot, ParticleElement.Stage stage) {
		return slot.cost.quads > 0 && slot.stage == stage;
	}

	private static void clearDepth(RenderTarget target) {
		var device = RenderSystem.getDevice();
		if (depth == null || depth.getWidth(0) != target.width || depth.getHeight(0) != target.height) {
			if (depth != null) {
				depthView.close();
				depth.close();
			}
			depth = device.createTexture("Candela particle depth",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, GpuFormat.D32_FLOAT, target.width, target.height, 1, 1);
			depthView = device.createTextureView(depth);
		}
		device.createCommandEncoder().clearDepthTexture(depth, 0.0);
	}

	private static RenderPass open(Elements.Slot slot, Frame frame) {
		Elements.draws++;
		return RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela particles " + slot.id, frame.layout, frame.lit, depthView);
	}

	private static CompiledRenderPipeline compiled(Elements.Slot slot, boolean veil, Frame frame) {
		CompiledRenderPipeline pipeline = RenderSystem.getCompiledPipelineNullable(slot.pipeline(veil), frame.layout.subpass(0));
		if (pipeline == null) throw new IllegalStateException("its pipeline does not compile");
		return pipeline;
	}

	/** For tests: sets the slot's pipelines and draws nothing. */
	private static void compile(Elements.Slot slot, Frame frame) {
		if (slot.failed) return;
		try {
			slot.ready();
			for (int veil = 0; veil < (slot.veil < 1 ? 2 : 1); veil++) {
				CompiledRenderPipeline pipeline = compiled(slot, veil == 1, frame);
				try (RenderPass pass = open(slot, frame)) {
					pass.setPipeline(pipeline);
				}
			}
		} catch (RuntimeException e) {
			slot.fail(e);
		}
	}

	private static void draw(Elements.Slot slot, boolean veil, Frame frame) {
		try {
			CompiledRenderPipeline pipeline = compiled(slot, veil, frame);
			// Loading a texture is not possible inside a pass.
			GpuTextureView sheet = texture(slot.element.sheet()), game = texture(TextureAtlas.LOCATION_PARTICLES), blocks = texture(TextureAtlas.LOCATION_BLOCKS);
			GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
			GpuTimer timer = slot.cost.timer(veil);
			timer.begin();
			try (RenderPass pass = open(slot, frame)) {
				pass.setPipeline(pipeline);
				LocalWindGpu.bind(pass);
				pass.setUniform("Lighting", frame.lighting);
				pass.setUniform("ElementView", ElementFrame.view());
				pass.setUniform("ElementHead", slot.head.currentBuffer());
				pass.setUniform("ElementData", slot.data.currentBuffer());
				pass.setUniform("DepthSampler", frame.sceneDepth, nearest);
				pass.setUniform("WaterDepthSampler", frame.waterDepth, nearest);
				pass.setUniform("SheetSampler", sheet, nearest);
				pass.setUniform("GameSheet", game, nearest);
				pass.setUniform("BlockSheet", blocks, nearest);
				ElementLight.bind(pass, frame.volume, frame.sunShadow);
				slot.element.bind(pass);
				pass.draw(6 * slot.cost.quads, 1, 0, 0);
			} finally {
				timer.end();
			}
		} catch (RuntimeException e) {
			slot.fail(e);
		}
	}

	private static GpuTextureView texture(Identifier id) {
		return Minecraft.getInstance().getTextureManager().getTexture(id).textureView();
	}
}
