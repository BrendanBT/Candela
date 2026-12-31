package dev.candela.render;

import dev.candela.weather.local.LocalWindGpu;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.rt.RayTracer;
import dev.candela.Feature;
import dev.candela.Settings;
import java.lang.ref.WeakReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

/** World-space particles evolve analytically on the GPU. No per-particle Java objects or readbacks. */
final class ParticlePass {
	private static final int[] BUDGET = {0, 256, 1024, 4096, 16384};
	private static final int[] SPARKS = {0, 4, 10, 24, 48};
	private static int count;
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/particles"))
		.withVertexShader(Candela.id("core/particles"))
		.withFragmentShader(Candela.id("core/particles"))
		.withBindGroupLayout(LocalWindGpu.add(BindGroupLayout.builder())
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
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

	static boolean needsVolume() {
		return needsEmitters() || Feature.PARTICLES.level() >= 3 && Settings.dust && Settings.particleDensity > 0;
	}

	static boolean needsEmitters() {
		return Settings.sparks && Feature.PARTICLES.on() && Settings.particleDensity > 0;
	}

	static final int STREAMS = 8;
	private static final int[] columns = new int[STREAMS * 3];
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static long lastScan, lastCell;
	private static int streams;

	// Sample the slice through the camera, nearest columns first, without requesting new chunks.
	private static void findStreams(ClientLevel level, Vec3 eye) {
		long tick = level.getGameTime();
		int x = (int) Math.floor(eye.x), y = (int) Math.floor(eye.y), z = (int) Math.floor(eye.z);
		long cell = BlockPos.asLong(x, y, z);
		if (world.refersTo(level) && tick >= lastScan && tick - lastScan < 4 && lastCell == cell) return;
		if (!world.refersTo(level)) world = new WeakReference<>(level);
		lastCell = cell;
		lastScan = tick;
		streams = 0;
		var pos = new BlockPos.MutableBlockPos();
		for (int radius = 0; radius <= 4; radius++) {
			for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
				if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
				var chunk = level.getChunkSource().getChunk((x + dx) >> 4, (z + dz) >> 4, ChunkStatus.FULL, false);
				if (chunk == null) continue;
				var state = chunk.getBlockState(pos.set(x + dx, y, z + dz));
				if (!state.is(Blocks.BUBBLE_COLUMN)) continue;
				columns[streams * 3] = x + dx;
				columns[streams * 3 + 1] = z + dz;
				columns[streams * 3 + 2] = state.getValue(BubbleColumnBlock.DRAG_DOWN) ? -1 : 1;
				if (++streams == STREAMS) return;
			}
		}
	}

	static void prepare(Std140Builder out, ClientLevel level, Vec3 eye, boolean submerged, int emitters) {
		int tier = (submerged ? Feature.UNDERWATER_PARTICLES : Feature.PARTICLES).level();
		int budget = BUDGET[tier] * Settings.particleDensity / 100;
		int dust = submerged ? (Settings.sediment ? budget / 3 : 0) : (Settings.dust ? budget / 4 : 0);
		int perLight = !submerged && needsEmitters() ? Math.max(1, SPARKS[tier] * Settings.particleDensity / 100) : 0;
		int sparks = perLight * emitters;
		int bubbles = submerged && Settings.bubbles ? budget / 10 : 0;
		if (bubbles > 0) findStreams(level, eye);
		int active = bubbles > 0 ? streams : 0;
		int perStream = active > 0 ? Math.max(1, tier * 16 * Settings.particleDensity / 100) : 0;
		count = dust + sparks + bubbles + active * perStream;
		out.putVec4(tier, Settings.particleLight ? 1 : 0, submerged ? 0 : emitters, perLight);
		// Rain and snow have their own pass, weather/rain.
		out.putVec4(dust, 0, sparks, bubbles);
		for (int i = 0; i < STREAMS; i++) {
			if (i < active) out.putVec4((float) (columns[i*3] + 0.5 - eye.x), (float) (columns[i*3+1] + 0.5 - eye.z), columns[i*3+2], perStream);
			else out.putVec4(0, 0, 0, 0);
		}
	}

	static void draw(RenderTarget target, GpuTextureView lit, GpuBuffer lighting, GpuTextureView shadows, GpuTextureView light, GpuTextureView blocks, GpuSampler nearest) {
		if (count == 0) return;
		GpuSampler linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Candela particles", LightingRenderer.colorLayout(), lit)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			LocalWindGpu.bind(pass);
			pass.setUniform("Lighting", lighting);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("WaterDepthSampler", WaterPass.ready() ? WaterPass.depthView() : target.getDepthTextureView(), nearest);
			pass.setUniform("ShadowSampler", shadows, nearest);
			pass.setUniform("LightSampler", light, nearest);
			pass.setUniform("BlockSampler", blocks, nearest);
			pass.setUniform("RayLightSampler", RayTracer.light(), linear);
			pass.setUniform("RayShadowSampler", RayTracer.shadow(), linear);
			pass.draw(6 * count, 1, 0, 0);
		}
	}
}
