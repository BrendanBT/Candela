package dev.candela.material;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.candela.Candela;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Draws the visible solid terrain a second time, through whichever renderer drew it first, with a fragment shader
 * that writes material data instead of colour. The renderer picks its usual pipeline and {@link #redirect} swaps it.
 */
public final class MaterialPass {
	private static final RenderPassLayout LAYOUT =
		RenderPassLayout.simple("Candela materials", GpuFormat.RGBA8_UNORM, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
	private static final RenderPassLayout RELIEF_LAYOUT =
		RenderPassLayout.simple("Candela parallax", GpuFormat.RGBA8_UNORM, GpuFormat.RGBA8_UNORM, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
	private static final BindGroupLayout INPUTS = inputs(false);
	private static final BindGroupLayout RELIEF_INPUTS = inputs(true);
	/** Pulls the second draw a hair closer, in case a driver rounds its depth differently from the first. */
	private static final DepthStencilState DEPTH = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 0.0F, 4.0F);
	private static final Vector4f EMPTY = new Vector4f(0.0F, 0.0F, 0.0F, 0.0F);

	private static final Map<RenderPipeline, RenderPipeline> VARIANTS = new IdentityHashMap<>();
	private static final Map<RenderPipeline, RenderPipeline> RELIEF = new IdentityHashMap<>();
	private static boolean parallax;
	private static boolean capturing;
	private static @Nullable GpuTextureView lightShareView;

	private final GpuTexture surface;
	private final GpuTexture albedo;
	private final GpuTextureView surfaceView;
	private final GpuTextureView albedoView;
	public final @Nullable GpuTextureView original;
	public final int width;
	public final int height;

	public MaterialPass(int width, int height, boolean relief) {
		this.width = width;
		this.height = height;
		int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST;
		this.surface = RenderSystem.getDevice().createTexture("Candela surface", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		this.albedo = RenderSystem.getDevice().createTexture("Candela albedo", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		this.surfaceView = RenderSystem.getDevice().createTextureView(this.surface);
		this.albedoView = RenderSystem.getDevice().createTextureView(this.albedo);
		this.original = relief ? RenderSystem.getDevice().createTextureView(RenderSystem.getDevice().createTexture(
			"Candela original albedo", usage, GpuFormat.RGBA8_UNORM, width, height, 1, 1)) : null;
		this.clear();
	}

	public GpuTextureView surface() {
		return this.surfaceView;
	}

	public GpuTextureView albedo() {
		return this.albedoView;
	}

	public void close() {
		if (original != null) {
			original.close();
			original.texture().close();
		}
		this.surfaceView.close();
		this.albedoView.close();
		this.surface.close();
		this.albedo.close();
	}

	private void clear() {
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		encoder.clearColorTexture(this.surface, EMPTY);
		encoder.clearColorTexture(this.albedo, EMPTY);
		if (original != null) {
			encoder.clearColorTexture(original.texture(), EMPTY);
		}
	}

	public void draw(RenderTarget target, ChunkSectionsToRender terrain, MaterialAtlas atlas, GpuBuffer lighting) {
		createLightShare();
		this.clear();
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true);
		GpuTextureView blocks = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		try (RenderPass pass = original == null
				? encoder.createRenderPass(() -> "Candela materials", LAYOUT, surfaceView, albedoView, target.getDepthTextureView())
				: encoder.createRenderPass(() -> "Candela parallax", RELIEF_LAYOUT, surfaceView, albedoView, original, target.getDepthTextureView())) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("Lighting", lighting);
			pass.setUniform("MaterialNormalSampler", atlas.normal(), original == null ? nearest : RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR, true));
			pass.setUniform("MaterialSpecularSampler", atlas.specular(), nearest);
			if (original != null) {
				pass.setUniform("BoundsSampler", atlas.heightBounds(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			}
			parallax = original != null;
			capturing = true;
			try {
				terrain.renderGroup(ChunkSectionLayerGroup.OPAQUE, pass, nearest, blocks, null, false, false);
				ParticleMarks.draw(pass);
			} finally {
				capturing = false;
			}
		}
	}

	/** Whether the material pass is drawing. */
	public static boolean capturing() {
		return capturing;
	}

	/** Called for every pipeline lookup. Outside the material pass this changes nothing. */
	public static RenderPipeline redirect(RenderPipeline pipeline) {
		return capturing ? (parallax ? RELIEF : VARIANTS).computeIfAbsent(pipeline, MaterialPass::variant) : pipeline;
	}

	private static BindGroupLayout inputs(boolean relief) {
		BindGroupLayout.Builder layout = BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("MaterialNormalSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("MaterialSpecularSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		if (relief) {
			layout.withUniform("BoundsSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		}
		return layout.build();
	}

	private static RenderPipeline variant(RenderPipeline original) {
		Identifier fragment = original.getShaders().get(ShaderType.FRAGMENT);
		Map<ShaderType, Identifier> shaders = new EnumMap<>(original.getShaders());
		// Particles bring their own vertex format and need none of the terrain's textures.
		boolean particle = Identifier.withDefaultNamespace("core/particle").equals(original.getShaders().get(ShaderType.VERTEX));
		shaders.put(ShaderType.FRAGMENT, Candela.id(particle ? "core/particle_mark" : "core/material"));
		if (particle) {
			shaders.put(ShaderType.VERTEX, Candela.id("core/particle_mark"));
		}

		ShaderDefines.Builder defines = ShaderDefines.builder();
		original.getShaderDefines().values().forEach(defines::define);
		original.getShaderDefines().flags().forEach(defines::define);
		if (fragment.getNamespace().equals("sodium")) {
			defines.define("CANDELA_SODIUM");
		}

		List<BindGroupLayout> bindings = new ArrayList<>(original.getBindGroupLayouts());
		if (!particle) {
			bindings.add(parallax ? RELIEF_INPUTS : INPUTS);
		}
		if (parallax) {
			defines.define("CANDELA_PARALLAX");
		}
		ColorTargetState[] outputs = new ColorTargetState[parallax ? 3 : 2];
		java.util.Arrays.fill(outputs, ColorTargetState.DEFAULT);
		return RenderPipeline.builder(new RenderPipeline.Snippet(
				shaders, Optional.of(defines.build()), Optional.of(bindings),
				outputs, outputs.length,
				Optional.of(DEPTH), Optional.of(original.getPolygonMode()), Optional.of(original.isCull()),
				original.getVertexFormatBindings().toArray(VertexFormat[]::new), Optional.of(original.getPrimitiveTopology()), original.pushConstantSize()))
			.withLocation(Candela.id((parallax ? "pipeline/parallax/" : "pipeline/material/") + original.getLocation().getNamespace() + "/" + original.getLocation().getPath()))
			.build();
	}

	/**
	 * While capturing, replaces the lightmap with one whose alpha says how much of a surface's light is daylight.
	 * Its colour is white, which leaves the plain surface colour in the vertex colour.
	 */
	public static GpuTextureView redirectLightmap(GpuTextureView lightmap, boolean water) {
		return capturing || water ? lightShareView : lightmap;
	}

	/** Has to run before a render pass begins. */
	public static void createLightShare() {
		if (lightShareView != null) {
			return;
		}
		ByteBuffer pixels = MemoryUtil.memAlloc(16 * 16 * 4);
		for (int sky = 0; sky < 16; sky++) {
			for (int block = 0; block < 16; block++) {
				float day = sky * sky;
				int share = Math.round(255.0F * day / (day + block * block + 0.5F));
				pixels.putInt((sky * 16 + block) * 4, share << 24 | 0xFFFFFF);
			}
		}
		GpuTexture texture = RenderSystem.getDevice().createTexture("Candela light share",
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, 16, 16, 1, 1);
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, 16, 16);
		MemoryUtil.memFree(pixels);
		lightShareView = RenderSystem.getDevice().createTextureView(texture);
	}
}
