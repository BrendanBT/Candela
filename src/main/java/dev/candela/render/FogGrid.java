package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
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
import dev.candela.Feature;
import dev.candela.Settings;
import java.lang.ref.WeakReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

/** Ultra only. Pack 64 depth slices into an 8 by 8 atlas so both rendering backends can use a normal render pass. */
final class FogGrid implements AutoCloseable {
	private static final GpuFormat FORMAT = GpuFormat.RGBA16_FLOAT;
	private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("Candela volumetrics", FORMAT);
	private static final RenderPipeline INJECT = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/fog_grid"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/fog_grid"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("FogHistory", UniformType.UNIFORM_BUFFER)
			.withUniform("ShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("EntitySampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("LightSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("SkyMapSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("PreviousFog", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("FarFieldSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.build())
		.withBindGroupLayout(CloudShade.layout())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private final GpuTextureView[] grids = new GpuTextureView[2];
	private final MappableRingBuffer history = new MappableRingBuffer(() -> "Candela fog history", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
		new Std140SizeCalculator().putMat4f().putVec4().get());
	private final Matrix4f previous = new Matrix4f();
	private final Vector3f previousLight = new Vector3f();
	private Vec3 previousCamera = Vec3.ZERO;
	private long lastTime;
	private int frame;
	private int strength;
	private int mode;
	private boolean shadows;
	final WeakReference<ClientLevel> level;

	FogGrid(ClientLevel level, int width, int height) {
		this.level = new WeakReference<>(level);
		// Keep memory bounded even on a 4K display.
		int cell = Math.max(8, Math.max((width + 319) / 320, (height + 179) / 180));
		for (int i = 0; i < grids.length; i++) {
			GpuTexture texture = RenderSystem.getDevice().createTexture("Candela fog grid " + i,
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT, FORMAT,
				((width + cell - 1) / cell) * 8, ((height + cell - 1) / cell) * 8, 1, 1);
			grids[i] = RenderSystem.getDevice().createTextureView(texture);
		}
	}

	GpuTextureView result() {
		return grids[frame & 1];
	}

	void draw(GpuBuffer lighting, GpuTextureView terrain, GpuTextureView entities, GpuTextureView light, GpuSampler nearest,
			Vec3 camera, Matrix4fc worldToClip, Vector3f sun) {
		long now = System.nanoTime();
		int settings = Feature.WEATHER.level() | Feature.GOD_RAYS.level() << 3 | Settings.shaftStrength << 6
			| Settings.shaftRange << 14 | (Settings.traceShafts ? 1 << 21 : 0);
		Vec3 delta = camera.subtract(previousCamera);
		boolean reuse = frame > 0 && now - lastTime < 200_000_000L && delta.lengthSqr() < 16.0 && sun.dot(previousLight) > 0.999F
			&& strength == Settings.volumetrics && shadows == Feature.SHADOWS.on() && settings == mode;
		// The cached volume is view dependent. Only skip injection while the projection and eye are unchanged.
		if (reuse && delta.lengthSqr() < 1.0e-10 && previous.equals(worldToClip, 0.000001F)
				&& now - lastTime < 8_333_333L) return;
		mode = settings;
		float blend = reuse ? Math.min(0.93F, (float) Math.exp((lastTime - now) / 85_000_000.0)) : 0.0F;
		history.rotate();
		try (GpuBufferSlice.MappedView data = history.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(data.data()).putMat4f(previous)
				.putVec4((float) delta.x, (float) delta.y, (float) delta.z, blend);
		}
		frame++;
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela volumetrics", LAYOUT, result())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(INJECT, pass.activeSubpass()));
			CloudShade.bind(pass);
			pass.setUniform("Lighting", lighting);
			pass.setUniform("FogHistory", history.currentBuffer());
			pass.setUniform("ShadowSampler", terrain, nearest);
			pass.setUniform("EntitySampler", entities, nearest);
			pass.setUniform("LightSampler", light, nearest);
			pass.setUniform("SkyMapSampler", SkyMap.view(), nearest);
			pass.setUniform("PreviousFog", grids[(frame & 1) ^ 1], RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.setUniform("FarFieldSampler", dev.candela.distant.FarTerrain.fieldView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
		lastTime = now;
		previous.set(worldToClip);
		previousLight.set(sun);
		previousCamera = camera;
		strength = Settings.volumetrics;
		shadows = Feature.SHADOWS.on();
	}

	@Override
	public void close() {
		history.close();
		for (GpuTextureView grid : grids) {
			grid.close();
			grid.texture().close();
		}
	}
}
