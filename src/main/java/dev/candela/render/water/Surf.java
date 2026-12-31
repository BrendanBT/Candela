package dev.candela.render.water;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Feature;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/**
 * The parts of the sea beyond the flat water: the shore field and its uniform block (Medium up), the moving surface
 * grid and the spray (High up). Visual only; the game's water stays flat. {@code WaterPass} drives it.
 */
public final class Surf {
	/** For tests: the water as it was before the sea's moving parts, for comparing pictures and cost. Read every frame. */
	public static final String OFF_PROPERTY = "candela.surfOff";
	private static final int MEDIUM = 2, HIGH = 3, EXTREME = 4;
	/** Grid cells: two triangles each, a near ring of fine cells inside a wide one. See wave_mesh.vsh. */
	private static final int NEAR_CELLS = 96, FINE_CELLS = 192, WIDE_CELLS = 128, SPRAY = 1500;

	private static final RenderPipeline MESH = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/wave_mesh"))
		.withVertexShader(Candela.id("core/wave_mesh"))
		.withFragmentShader(Candela.id("core/wave_mesh"))
		.withBindGroupLayout(add(BindGroupLayout.builder()
			.withUniform("GameMaskSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("ShoreTint", UniformType.COMBINED_IMAGE_SAMPLER)).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withDepthStencilState(DepthStencilState.DEFAULT)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.withCull(false)
		.build();
	private static final RenderPipeline DROPS = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/spray"))
		.withVertexShader(Candela.id("core/spray"))
		.withFragmentShader(Candela.id("core/spray"))
		.withBindGroupLayout(add(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.withCull(false)
		.build();

	private static @Nullable Matrix4f projection;
	private static @Nullable GpuBuffer block;
	private static int quality;

	private Surf() {
	}

	/** What include/surf.glsl needs from a pipeline. */
	public static BindGroupLayout.Builder add(BindGroupLayout.Builder layout) {
		return layout.withUniform("Surf", UniformType.UNIFORM_BUFFER)
			.withUniform("ShoreMap", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("ShoreJoin", UniformType.COMBINED_IMAGE_SAMPLER);
	}

	public static void projection(Matrix4fc value) {
		projection = new Matrix4f(value);
	}

	/** Once a frame, outside any render pass and before {@link #bind}. */
	public static void prepare() {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null || projection == null) return;
		var camera = client.gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
		quality = Boolean.getBoolean(OFF_PROPERTY) ? 1 : Feature.WATER.level();
		// Low keeps the flat water: no survey there.
		if (quality >= MEDIUM) ShoreField.frame(client.level, camera.pos);
		else ShoreField.idle();
		SeaSurface.frame(client.level, camera.pos);
		block = WaveFrame.write(client.level, camera.pos, new Matrix4f(projection).mul(camera.viewRotationMatrix), quality);
	}

	public static void bind(RenderPass pass) {
		if (block == null) prepare();
		pass.setUniform("Surf", block);
		pass.setUniform("ShoreMap", ShoreField.view(), nearest());
		pass.setUniform("ShoreJoin", ShoreField.joinView(), nearest());
	}

	/** Into the water's surface and depth textures, over the flat tops the terrain drew. */
	public static void mesh(RenderPass pass, GpuTextureView gameMask) {
		if (quality < HIGH || !ShoreField.ready()) return;
		pass.setPipeline(RenderSystem.getCompiledPipeline(MESH, pass.activeSubpass()));
		bind(pass);
		pass.setUniform("GameMaskSampler", gameMask, nearest());
		pass.setUniform("ShoreTint", ShoreField.tintView(), nearest());
		int near = quality >= EXTREME ? FINE_CELLS : NEAR_CELLS;
		pass.draw((near * near + WIDE_CELLS * WIDE_CELLS) * 6, 1, 0, 0);
	}

	/** Over the drawn water. {@code depth} is the scene's. */
	public static void spray(RenderPass pass, GpuBuffer lighting, GpuTextureView depth) {
		if (quality < HIGH || !ShoreField.ready()) return;
		pass.setPipeline(RenderSystem.getCompiledPipeline(DROPS, pass.activeSubpass()));
		bind(pass);
		pass.setUniform("Lighting", lighting);
		pass.setUniform("DepthSampler", depth, nearest());
		pass.draw(SPRAY * (quality >= EXTREME ? 3 : 1) * 6, 1, 0, 0);
	}

	private static GpuSampler nearest() {
		return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
	}
}
