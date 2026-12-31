package dev.candela.particle;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.render.GpuTimer;
import dev.candela.weather.local.LocalWind;
import dev.candela.weather.local.Wind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.phys.Vec3;

/**
 * Dense mist faked cheaply: a few large puffs, each one quad whose shader scatters small square specks. Nothing is
 * simulated or kept; a puff's place follows from the time. Meant for any soft matter (surf, cave mist, dust, snow): give it
 * {@link Source}s. It needs nothing from the simulation, so a level without compute particles can use it alone.
 */
public final class FauxPuffs {
	/** Puffs come from a box's open sides (bits +x, -x, +z, -z) and drift with the wind. */
	public record Source(double x, double y, double z, float halfX, float halfZ, int open, int puffs, float radius, float rise, float density,
			float life, boolean spray) {
	}

	/** The most puffs of one source and in all. */
	public record Limit(int each, int all) {
		public static final Limit HIGH = new Limit(40, 150);
		public static final Limit EXTREME = new Limit(64, 320);
	}

	private static final int SOURCES = 48;
	private static final int BYTES = 16 + SOURCES * 64;
	public static final GpuTimer TIME = new GpuTimer();
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/faux_puff"))
		.withVertexShader(Candela.id("core/faux_puff"))
		.withFragmentShader(Candela.id("core/faux_puff"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("FauxPuffs", UniformType.UNIFORM_BUFFER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("ShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("BlockSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("LightSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withCull(false)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.build();

	private static MappableRingBuffer uniforms;
	/** The wind each source drifts in, eased so that a gust never makes a puff jump. */
	private static final Map<Source, double[]> WINDS = new HashMap<>();
	private static int drawn;

	private FauxPuffs() {
	}

	/** Puffs in the last frame drawn. */
	public static int drawn() {
		return drawn;
	}

	static void draw(RenderTarget target, GpuTextureView lit, RenderPassLayout layout, GpuBuffer lighting, GpuTextureView shadows,
			GpuTextureView blocks, GpuTextureView light, GpuTextureView waterDepth, List<Source> sources, Limit limit, Vec3 eye, ClientLevel level) {
		drawn = 0;
		if (sources.isEmpty()) return;
		if (uniforms == null) {
			uniforms = new MappableRingBuffer(() -> "Candela faux puffs", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, BYTES);
		}
		int count = Math.min(sources.size(), SOURCES);
		double wanted = 0;
		for (int i = 0; i < count; i++) wanted += Math.min(limit.each(), sources.get(i).puffs());
		double fit = Math.min(1, limit.all() / Math.max(1, wanted));
		if (WINDS.size() > SOURCES * 4) WINDS.clear();
		double seconds = (level.getGameTime() + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false)) * 0.05 % 3600.0;
		uniforms.rotate();
		try (GpuBufferSlice.MappedView mapped = uniforms.currentBuffer().map(false, true)) {
			Std140Builder out = Std140Builder.intoBuffer(mapped.data());
			out.putVec4((float) seconds, count, 0, 0);
			for (int i = 0; i < SOURCES; i++) {
				if (i >= count) {
					for (int k = 0; k < 4; k++) out.putVec4(0, 0, 0, 0);
					continue;
				}
				Source s = sources.get(i);
				Wind now = LocalWind.sample(s.x(), s.y() + 3, s.z());
				double[] wind = WINDS.computeIfAbsent(s, k -> new double[] {now.x(), now.z()});
				wind[0] += (now.x() - wind[0]) * 0.02;
				wind[1] += (now.z() - wind[1]) * 0.02;
				int puffs = (int) Math.min(limit.each(), Math.floor(Math.min(limit.each(), s.puffs()) * fit + 1.0e-6));
				out.putVec4((float) (s.x() - eye.x), (float) (s.y() - eye.y), (float) (s.z() - eye.z), drawn);
				out.putVec4(s.halfX(), s.rise(), s.halfZ(), s.open());
				out.putVec4(puffs, s.radius(), s.density(), s.life());
				// The seed comes from the place in the world, so it does not change with the camera.
				out.putVec4((float) wind[0], (float) wind[1], (float) (Math.floorMod((long) Math.floor(s.x() * 7 + s.z() * 131), 997L)), s.spray() ? 1 : 0);
				drawn += puffs;
			}
		}
		if (drawn == 0) return;
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		TIME.begin();
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela faux puffs", layout, lit)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("Lighting", lighting);
			pass.setUniform("FauxPuffs", uniforms.currentBuffer());
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("WaterDepthSampler", waterDepth, nearest);
			pass.setUniform("ShadowSampler", shadows, nearest);
			pass.setUniform("BlockSampler", blocks, nearest);
			pass.setUniform("LightSampler", light, nearest);
			pass.draw(6 * drawn, 1, 0, 0);
		}
		TIME.end();
	}
}
