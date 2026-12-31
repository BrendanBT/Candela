package dev.candela.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.Settings;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * Glow around light sources and very bright things: the linear scene is filtered down through half sizes, tent filtered back up and added to itself.
 * {@link BloomLevel} says what the quality levels change.
 * It goes into the float scene before tone mapping, so the SDR resolve and the HDR10 output both see it exactly once.
 */
public final class BloomPass {
	public static final GpuTimer TIME = new GpuTimer();
	public static final GpuTimer FIRST_TIME = new GpuTimer();
	public static final GpuTimer APPLY_TIME = new GpuTimer();
	// The levels hold light only, so half the memory traffic of the scene's own format is enough.
	private static final GpuFormat FORMAT = GpuFormat.RG11B10_FLOAT;
	private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("Candela bloom", FORMAT);
	private static final RenderPassLayout SCENE_LAYOUT = RenderPassLayout.simple("Candela bloom apply", GpuFormat.RGBA16_FLOAT);
	private static final ColorTargetState ADD = new ColorTargetState(new BlendFunction(BlendFactor.ONE, BlendFactor.ONE));
	private static final Map<String, RenderPipeline> FIRST = Stream.of("LIGHT", "FOUR", "INNER", "ALL").collect(Collectors.toMap(
		taps -> taps, taps -> pipeline("first_" + taps.toLowerCase(Locale.ROOT), "core/bloom_down", ColorTargetState.DEFAULT, "FIRST", taps)));
	private static final RenderPipeline DOWN = pipeline("down", "core/bloom_down", ColorTargetState.DEFAULT);
	private static final RenderPipeline UP = pipeline("up", "core/bloom_up", ADD);
	private static final RenderPipeline APPLY = pipeline("apply", "core/bloom_up", ADD, "APPLY");
	private static final RenderPipeline APPLY_SINGLE = pipeline("apply_single", "core/bloom_up", ADD, "APPLY", "SINGLE");

	private static GpuTextureView @Nullable [] levels;
	private static @Nullable MappableRingBuffer ubo;
	private static int width, height, shift;

	private static RenderPipeline pipeline(String name, String shader, ColorTargetState blend, String... defines) {
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/bloom_" + name))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Candela.id(shader))
			.withBindGroupLayout(BindGroupLayout.builder()
				.withUniform("Bloom", UniformType.UNIFORM_BUFFER)
				.withUniform("SourceSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				// Only the first level reads these, to find what emits light.
				.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
				.withUniform("BlockSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("SurfaceSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("AlbedoSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(blend);
		for (String define : defines) builder.withShaderDefine(define);
		return builder.build();
	}

	private static int level() {
		return Settings.hdr && Settings.bloom() > 0 ? Feature.BLOOM_QUALITY.level() : 0;
	}

	/** Whether bloom on its own asks for the light volume to be kept current. */
	static boolean needsVolume() {
		return level() > 0 && BloomLevel.of(level()).volume();
	}

	/** Width of the largest level, 0 while nothing is kept. */
	public static int firstWidth() {
		return levels == null ? 0 : levels[0].texture().getWidth(0);
	}

	/** Number of half sizes in use, 0 while bloom is off and nothing is kept. */
	public static int levelCount() {
		return levels == null ? 0 : levels.length;
	}

	static void release() {
		if (levels != null) {
			for (GpuTextureView view : levels) {
				view.close();
				view.texture().close();
			}
			levels = null;
		}
		if (ubo != null) {
			ubo.close();
			ubo = null;
		}
		width = height = shift = 0;
	}

	private static void allocate(int w, int h, BloomLevel quality) {
		int count = quality.count(h);
		if (levels != null && width == w && height == h && shift == quality.shift() && levels.length == count) return;
		release();
		width = w;
		height = h;
		shift = quality.shift();
		var device = RenderSystem.getDevice();
		levels = new GpuTextureView[count];
		for (int i = 0; i < count; i++) {
			levels[i] = device.createTextureView(device.createTexture("Candela bloom", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT,
				FORMAT, Math.max(1, w >> (i + shift)), Math.max(1, h >> (i + shift)), 1, 1));
		}
		ubo = new MappableRingBuffer(() -> "Candela bloom", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 32 + BloomBeams.BYTES);
	}

	/**
	 * @param daylight 0 at night and underground, 1 in open daylight
	 * @param traced path or ray traced lighting reaches far above diffuse white in the sun
	 * @param blocks the light volume's blocks, which mark light sources
	 * @param eye origin of camera relative positions
	 * @param blockEntities searched for beams
	 * @param blocksCurrent whether {@code blocks} was updated this frame
	 * @param surface material data, only read while the lighting uniforms say it is there, like {@code albedo}
	 */
	static void draw(RenderTarget target, GpuTextureView scene, Matrix4fc worldToClip, Vector3fc sun, float daylight, boolean traced,
			GpuBuffer lighting, GpuTextureView blocks, GpuTextureView surface, GpuTextureView albedo,
			Vec3 eye, List<BlockEntityRenderState> blockEntities, boolean blocksCurrent) {
		if (level() == 0) {
			release();
			return;
		}
		BloomLevel quality = BloomLevel.of(level());
		int percent = Settings.bloom();
		allocate(target.width, target.height, quality);
		float exposure = Settings.exposure * 0.01F;
		// Sunlit white must stay below the threshold by day; at night lamps only reach diffuse white.
		float day = (traced ? 2.8F : 1.15F) * Math.max(1.0F, exposure);
		float threshold = 0.75F + (day - 0.75F) * daylight;
		float knee = 0.2F - 0.05F * daylight;
		Vector4f clip = worldToClip.transform(new Vector4f(sun.x(), sun.y(), sun.z(), 0.0F));
		boolean sunSeen = daylight > 0.0F && clip.w > 0.0F;
		ubo.rotate();
		try (var map = ubo.currentBuffer().map(false, true)) {
			var data = map.data();
			int beams = BloomBeams.write(data.duplicate().order(data.order()).position(32), blockEntities, eye);
			data.putFloat(threshold).putFloat(knee).putFloat(exposure).putFloat(percent * 0.01F / (levels.length + quality.missing()))
				.putFloat(blocksCurrent ? 1.0F : 0.0F).putFloat(beams).putFloat(0.0F).putFloat(sunSeen ? 4.0F * daylight : 0.0F);
		}
		GpuTextureView depth = target.getDepthTextureView();
		TIME.begin();
		GpuTextureView[] emitters = {blocks, surface, albedo};
		pass(FIRST.get(quality.first()), LAYOUT, levels[0], scene, depth, lighting, emitters, FIRST_TIME);
		for (int i = 1; i < levels.length; i++) pass(DOWN, LAYOUT, levels[i], levels[i - 1], depth, lighting, emitters, null);
		for (int i = levels.length - 2; i >= 0; i--) pass(UP, LAYOUT, levels[i], levels[i + 1], depth, lighting, emitters, null);
		pass(quality.smooth() ? APPLY : APPLY_SINGLE, SCENE_LAYOUT, scene, levels[0], depth, lighting, emitters, APPLY_TIME);
		TIME.end();
	}

	private static void pass(RenderPipeline pipeline, RenderPassLayout layout, GpuTextureView to, GpuTextureView from, GpuTextureView depth,
			GpuBuffer lighting, GpuTextureView[] emitters, @Nullable GpuTimer timer) {
		try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela bloom", layout, to)) {
			if (timer != null) timer.begin(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
			pass.setUniform("Bloom", ubo.currentBuffer());
			pass.setUniform("SourceSampler", from, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.setUniform("DepthSampler", depth, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
			var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
			pass.setUniform("Lighting", lighting);
			pass.setUniform("BlockSampler", emitters[0], nearest);
			pass.setUniform("SurfaceSampler", emitters[1], nearest);
			pass.setUniform("AlbedoSampler", emitters[2], nearest);
			pass.draw(3, 1, 0, 0);
			if (timer != null) timer.end(pass);
		}
	}
}
