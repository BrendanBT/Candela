package dev.candela.weather.light;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.candela.Feature;
import dev.candela.Quality;
import java.util.concurrent.Executor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The light volume for shaders ({@code candela:cloud_light_volume.glsl}): its textures, sampler and uniform values.
 * Exists at High and Extreme cloud quality only. Everything declared is always bound. Render thread only.
 */
public final class CloudLightVolume {
	public static final String UNIFORM = "CloudLightVolume";
	public static final String OLD_SAMPLER = "CloudLightOldSampler";
	public static final String NEW_SAMPLER = "CloudLightNewSampler";
	/** Nine vec4: see the include. */
	public static final int BYTES = 144;

	private static @Nullable LightBuilds builds;
	private static @Nullable LightTextures textures;
	private static @Nullable MappableRingBuffer ubo;
	private static @Nullable ClientLevel world;
	private static final LightUniforms values = new LightUniforms();

	private CloudLightVolume() {
	}

	/** Whether the settings ask for this light at all. */
	public static boolean wanted() {
		Quality quality = Feature.CLOUDS.get();
		return quality == Quality.HIGH || quality == Quality.ULTRA;
	}

	/** Once a frame, outside any render pass. {@code spans} may be null: the last light is kept. */
	public static void update(@Nullable SpanSource spans, Executor worker) {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null || !wanted()) {
			release();
			return;
		}
		LightGrid grid = Feature.CLOUDS.get() == Quality.ULTRA ? LightGrid.EXTREME : LightGrid.HIGH;
		if (builds == null || world != client.level || !textures.grid().equals(grid)) {
			release();
			world = client.level;
			builds = new LightBuilds(grid);
			textures = new LightTextures(grid);
		}
		Vec3 camera = client.gameRenderer.mainCamera().position();
		builds.update(values.now(), values.sunAngle(), spans, camera.x, camera.z, worker, textures);
	}

	/** To add to a pipeline that includes the shader. */
	public static BindGroupLayout layout() {
		return BindGroupLayout.builder().withUniform(UNIFORM, UniformType.UNIFORM_BUFFER)
			.withUniform(OLD_SAMPLER, UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform(NEW_SAMPLER, UniformType.COMBINED_IMAGE_SAMPLER).build();
	}

	/** Binds all three, at any quality: without a volume the shader reads full light. {@link #wanted} gates the cost. */
	public static void bind(RenderPass pass, GpuBufferSlice uniforms) {
		if (textures == null) textures = new LightTextures(LightGrid.HIGH);
		LightFrames frames = builds == null ? null : builds.frames();
		boolean shown = frames != null && frames.shown();
		pass.setUniform(UNIFORM, uniforms);
		pass.setUniform(OLD_SAMPLER, textures.view(shown ? frames.older() : 0), sampler());
		pass.setUniform(NEW_SAMPLER, textures.view(shown ? frames.newer() : 0), sampler());
	}

	public static GpuSampler sampler() {
		return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
	}

	/** This frame's uniform block. Call once a frame, outside any render pass. */
	public static GpuBufferSlice uniforms() {
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela cloud light", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, BYTES);
		}
		ubo.rotate();
		try (var mapped = ubo.currentBuffer().map(false, true)) {
			values.write(mapped.data(), builds);
		}
		return ubo.currentBuffer().slice();
	}

	/** Lights a tower from inside: slot 0 or 1, a world place, strength 0 to end it. */
	public static void flash(int slot, double x, double y, double z, float strength) {
		// The game's "Hide Sky Flashes" also stills ours.
		values.flash(slot, x, y, z, net.minecraft.client.Minecraft.getInstance().options.hideLightningFlash().get() ? 0.0F : strength);
	}

	/** The strength of dark against lit, 1 as designed. */
	public static void drama(float strength) {
		values.drama(strength);
	}

	public static double buildMilliseconds() {
		return builds == null ? 0 : builds.buildMilliseconds();
	}

	public static void release() {
		if (textures != null) textures.close();
		if (ubo != null) ubo.close();
		textures = null;
		ubo = null;
		builds = null;
		world = null;
	}
}
