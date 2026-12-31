package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.weather.cloud.CloudShade;
import dev.candela.Candela;
import dev.candela.material.MaterialPass;
import dev.candela.render.water.Surf;
import dev.candela.rt.RayTracer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.Vec3;
import dev.candela.weather.local.LocalWindGpu;
import dev.candela.weather.wind.SwayBinding;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * Replaces the game's flat water. Before the frame, the water surface is drawn into its own textures and into the game's water
 * mask, the one that keeps water out of boats, so the game leaves it out. Once the land is lit, the water goes on top.
 */
public final class WaterPass {
	private static final RenderPassLayout SURFACE_LAYOUT = RenderPassLayout.simple("Candela water surface", GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
	private static final BindGroupLayout SURFACE_INPUTS = BindGroupLayout.builder()
		.withUniform("WaterSprites", UniformType.UNIFORM_BUFFER)
		.withUniform("GameMaskSampler", UniformType.COMBINED_IMAGE_SAMPLER)
		.build();
	private static final RenderPipeline MASK = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/water_mask"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/water_mask"))
		.withBindGroupLayout(BindGroupLayout.builder().withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();
	private static final RenderPipeline WATER = water(false);
	/** The same under the physical sky. */
	private static final RenderPipeline WATER_SKY = water(true);

	private static RenderPipeline water(boolean sky) {
		BindGroupLayout.Builder inputs = Surf.add(LocalWindGpu.add(BindGroupLayout.builder()))
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("ShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("RayMirrorSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("FarFieldSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("FarMaskSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("LightSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		if (sky) inputs.withUniform("SkySampler", UniformType.COMBINED_IMAGE_SAMPLER);
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id(sky ? "pipeline/water_sky" : "pipeline/water"))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Candela.id("core/water"))
			.withBindGroupLayout(inputs.build())
			.withBindGroupLayout(CloudShade.layout())
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(ColorTargetState.DEFAULT);
		if (sky) builder.withShaderDefine("CANDELA_SKY");
		return builder.build();
	}

	private static final Map<RenderPipeline, RenderPipeline> VARIANTS = new IdentityHashMap<>();
	private static final Vector4f EMPTY = new Vector4f(0.0F, 0.0F, 0.0F, 0.0F);

	private static boolean capturing;
	private static @Nullable ChunkSectionsToRender terrain;
	private static @Nullable WaterPass current;
	private static @Nullable MappableRingBuffer sprites;

	private final int width;
	private final int height;
	private final GpuTexture surface;
	private final GpuTexture depth;
	private final GpuTextureView surfaceView;
	private final GpuTextureView depthView;

	private WaterPass(int width, int height) {
		this.width = width;
		this.height = height;
		int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST;
		this.surface = RenderSystem.getDevice().createTexture("Candela water surface", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		this.depth = RenderSystem.getDevice().createTexture("Candela water depth", usage, GpuFormat.D32_FLOAT, width, height, 1, 1);
		this.surfaceView = RenderSystem.getDevice().createTextureView(this.surface);
		this.depthView = RenderSystem.getDevice().createTextureView(this.depth);
	}

	private void close() {
		this.surfaceView.close();
		this.depthView.close();
		this.surface.close();
		this.depth.close();
	}

	/** Depth below the local free surface, including the fractional height of flowing water. */
	static void medium(Std140Builder out, ClientLevel level, Vec3 eye, boolean submerged) {
		if (!submerged) {
			out.putVec4(0, 0, 0, 0);
			return;
		}
		BlockPos.MutableBlockPos p = BlockPos.containing(eye).mutable();
		int color = BiomeColors.getAverageWaterColor(level, p);
		float depth = 0.01F;
		for (int i = 0; i < 48; i++) {
			var fluid = level.getFluidState(p);
			if (!fluid.is(FluidTags.WATER)) break;
			depth = Math.max(depth, (float) (p.getY() - eye.y) + fluid.getHeight(level, p));
			p.setY(p.getY() + 1);
		}
		out.putVec4((color >> 16 & 255) / 255.0F, (color >> 8 & 255) / 255.0F, (color & 255) / 255.0F, depth);
	}

	/** Terrain of the coming frame, or null when Candela does not draw the water in it. */
	static void prepare(@Nullable ChunkSectionsToRender next) {
		terrain = next;
	}

	/** Makes the game look at its water mask in every frame that Candela fills it. */
	public static boolean wanted() {
		return terrain != null;
	}

	/** Runs right after the game has filled its mask, before anything is drawn. */
	public static void capture(RenderTarget gameMask) {
		if (terrain == null) {
			return;
		}
		MaterialPass.createLightShare();
		// The terrain draws do this where they can carry the sway.
		if (!SwayBinding.ready()) LocalWindGpu.prepare();
		LightingRenderer.WATER_TIME.begin();
		Surf.prepare();
		if (current == null || current.width != gameMask.width || current.height != gameMask.height) {
			if (current != null) {
				current.close();
			}
			current = new WaterPass(gameMask.width, gameMask.height);
		}
		if (sprites == null) {
			sprites = new MappableRingBuffer(() -> "Candela water sprites", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, new Std140SizeCalculator().putVec4().putVec4().putVec4().get());
		}
		TextureAtlas atlas = Minecraft.getInstance().getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		sprites.rotate();
		try (GpuBufferSlice.MappedView mapped = sprites.currentBuffer().map(false, true)) {
			Std140Builder out = Std140Builder.intoBuffer(mapped.data());
			for (String name : new String[] {"block/water_still", "block/water_flow", "block/water_overlay"}) {
				TextureAtlasSprite sprite = atlas.getSprite(Identifier.withDefaultNamespace(name));
				out.putVec4(sprite.getU0(), sprite.getV0(), sprite.getU1(), sprite.getV1());
			}
		}

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		encoder.clearColorTexture(current.surface, EMPTY);
		encoder.clearDepthTexture(current.depth, 0.0);
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		try (RenderPass pass = encoder.createRenderPass(() -> "Candela water surface", SURFACE_LAYOUT, current.surfaceView, current.depthView)) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("WaterSprites", sprites.currentBuffer());
			pass.setUniform("GameMaskSampler", gameMask.getColorTextureView(), nearest);
			capturing = true;
			try {
				terrain.renderGroup(ChunkSectionLayerGroup.TRANSLUCENT, pass, nearest, Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), null, false, false);
			} finally {
				capturing = false;
			}
			Surf.mesh(pass, gameMask.getColorTextureView());
		}
		try (RenderPass pass = encoder.createRenderPass(() -> "Candela water mask", RenderPassLayouts.WATER_MASK, gameMask.getColorTextureView())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(MASK, pass.activeSubpass()));
			pass.setUniform("WaterDepthSampler", current.depthView, nearest);
			pass.draw(3, 1, 0, 0);
		}
		LightingRenderer.WATER_TIME.end();
	}

	/** Draws the water over the lit scene. {@code scene} is a copy of what {@code target} shows. */
	static void draw(RenderTarget target, GpuBuffer lighting, GpuTextureView scene, GpuTextureView shadows, GpuSampler nearest, GpuTextureView lit, GpuTextureView lamps) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Candela water", LightingRenderer.colorLayout(), lit)) {
			boolean sky = PhysicalSky.ready();
			pass.setPipeline(RenderSystem.getCompiledPipeline(sky ? WATER_SKY : WATER, pass.activeSubpass()));
			if (sky) pass.setUniform("SkySampler", PhysicalSky.view(), PhysicalSky.sampler());
			LocalWindGpu.bind(pass);
			Surf.bind(pass);
			CloudShade.bind(pass);
			pass.setUniform("Lighting", lighting);
			pass.setUniform("SceneSampler", scene, nearest);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("ShadowSampler", shadows, nearest);
			pass.setUniform("WaterDepthSampler", current.depthView, nearest);
			pass.setUniform("WaterSampler", current.surfaceView, nearest);
			pass.setUniform("RayMirrorSampler", RayTracer.mirror(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.setUniform("FarFieldSampler", dev.candela.distant.FarTerrain.fieldView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
			pass.setUniform("FarMaskSampler", dev.candela.distant.FarTerrain.maskView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
			pass.setUniform("LightSampler", lamps, nearest);
			pass.draw(3, 1, 0, 0);
			Surf.spray(pass, lighting, target.getDepthTextureView());
		}
	}

	/** The water's depth and data, or null if there is none this frame. */
	public static @Nullable GpuTextureView depthView() {
		return ready() ? current.depthView : null;
	}

	static @Nullable GpuTextureView surfaceView() {
		return ready() ? current.surfaceView : null;
	}

	static boolean ready() {
		return terrain != null && current != null;
	}

	public static boolean capturing() {
		return capturing;
	}

	static RenderPipeline redirect(RenderPipeline pipeline) {
		return capturing ? VARIANTS.computeIfAbsent(pipeline, WaterPass::variant) : pipeline;
	}

	private static RenderPipeline variant(RenderPipeline original) {
		Map<ShaderType, Identifier> shaders = new EnumMap<>(original.getShaders());
		boolean sodium = shaders.get(ShaderType.FRAGMENT).getNamespace().equals("sodium");
		shaders.put(ShaderType.FRAGMENT, Candela.id("core/water_surface"));
		ShaderDefines.Builder defines = ShaderDefines.builder();
		original.getShaderDefines().values().forEach(defines::define);
		original.getShaderDefines().flags().forEach(defines::define);
		if (sodium) {
			defines.define("CANDELA_SODIUM");
		}
		List<BindGroupLayout> bindings = new ArrayList<>(original.getBindGroupLayouts());
		bindings.add(SURFACE_INPUTS);
		return RenderPipeline.builder(new RenderPipeline.Snippet(
				shaders, Optional.of(defines.build()), Optional.of(bindings), new ColorTargetState[] {ColorTargetState.DEFAULT}, 1,
				Optional.of(DepthStencilState.DEFAULT), Optional.of(original.getPolygonMode()), Optional.of(false),
				original.getVertexFormatBindings().toArray(VertexFormat[]::new), Optional.of(original.getPrimitiveTopology()), original.pushConstantSize()))
			.withLocation(Candela.id("pipeline/water_surface/" + original.getLocation().getNamespace() + "/" + original.getLocation().getPath()))
			.build();
	}
}
