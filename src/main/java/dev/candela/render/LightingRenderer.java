package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.ResourceHandle;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.DeviceType;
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
import dev.candela.Health;
import dev.candela.Quality;
import dev.candela.Settings;
import dev.candela.distant.FarTerrain;
import dev.candela.material.MaterialAtlas;
import dev.candela.material.MaterialPass;
import dev.candela.material.ParticleMarks;
import dev.candela.particle.base.ElementDraw;
import dev.candela.particle.base.ElementFrame;
import dev.candela.particle.base.ParticleElement;
import dev.candela.rt.RayTracer;
import dev.candela.world.LightVolume;
import dev.candela.world.ShadowGeometry;
import dev.candela.weather.cloud.CloudDepth;
import dev.candela.weather.rain.CoverMap;
import dev.candela.weather.rain.RainPass;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/**
 * The raster tier: sun shadows, light GI and haze. Everything is combined in one full-screen pass that reads the
 * finished frame and its depth, so it does not care which mod drew the terrain.
 */
public final class LightingRenderer {
	private static final WeatherField WEATHER = new WeatherField();
	private static final int UBO_SIZE = baseUboCalculator().get();

	private static Std140SizeCalculator baseUboCalculator() {
		Std140SizeCalculator calc = new Std140SizeCalculator()
			.putMat4f().putMat4f().putMat4f().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putVec4().putMat4f().putVec4().putVec4().putMat4f().putVec4().putVec4().putVec4();
		for (int i = 0; i < 1 + 33 + 6 + WeatherField.VECTORS + ParticlePass.STREAMS + 1 + WaveWind.VECTORS + 3; i++) {
			calc.putVec4();
		}
		return calc;
	}
	private static final float[] TORCH_POS = new float[64];
	private static final float[] TORCH_COLOR = new float[64];
	private static final int[] SHADOW_SIZES = {1024, 2048, 4096, 4096};
	private static final int[] AO_SAMPLES = {1, 8, 12, 24, 24};
	private static final float[] AO_RADIUS = {1.0F, 1.6F, 1.6F, 2.4F, 2.4F};
	private static final long GI_STEP_NANOS = 1_000_000_000L / 60L;
	/** Radians. Small enough that shadow edges glide, large enough to skip most frames. */
	private static final float LIGHT_ANGLE_STEP = (float) Math.toRadians(0.05);

	private static final RenderPassLayout LIGHT_LAYOUT = RenderPassLayout.simple("Candela light volume", GpuFormat.RGBA16_FLOAT);
	private static final RenderPipeline PROPAGATE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/propagate"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/propagate"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("BlockSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("LightSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("ShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();
	/** Without materials, with materials, and with rays as well. Weak hardware should not carry code it never uses. */
	private static final RenderPipeline[] COMPOSITE = {compositeVariant("plain"), compositeVariant("pbr", "CANDELA_PBR"), compositeVariant("rays", "CANDELA_PBR", "CANDELA_RAYS")};
	/** The same three under the physical sky; the others stay as they were. */
	private static final RenderPipeline[] COMPOSITE_SKY = {compositeVariant("sky_plain", "CANDELA_SKY", "CANDELA_SKY_AMBIENT"),
		compositeVariant("sky_pbr", "CANDELA_PBR", "CANDELA_SKY", "CANDELA_SKY_AMBIENT"),
		compositeVariant("sky_rays", "CANDELA_PBR", "CANDELA_RAYS", "CANDELA_SKY", "CANDELA_SKY_AMBIENT")};

	public static final GpuTimer SHADOW_TIME = new GpuTimer();
	public static final GpuTimer MATERIAL_TIME = new GpuTimer();
	public static final GpuTimer GI_TIME = new GpuTimer();
	public static final GpuTimer ENTITY_TIME = new GpuTimer();
	/** Finding the water, before the frame. */
	public static final GpuTimer WATER_TIME = new GpuTimer();
	public static final GpuTimer WATER_DRAW_TIME = new GpuTimer();
	public static final GpuTimer RAY_TIME = new GpuTimer();
	public static final GpuTimer AIR_TIME = new GpuTimer();
	public static final GpuTimer COMPOSITE_TIME = new GpuTimer();

	private static final ShadowGeometry GEOMETRY = new ShadowGeometry();
	private static ShadowMap shadowMap;
	private static LightVolume volume;
	private static MappableRingBuffer ubo;
	private static final Matrix4f PROJECTION = new Matrix4f();
	private static MaterialPass materials;
	private static AirPass air;
	private static EntityShadows entityShadows;
	private static GpuTexture scene;
	private static GpuTextureView radiance;
	private static GpuTextureView wetRadiance;
	private static final RenderPipeline RESOLVE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/resolve"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/resolve"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
			.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT).build();
	private static GpuTextureView sceneView;
	private static float skyExposure = 1.0F;
	private static long lastGiStep;
	private static long lastExposure;
	private static final Vector4f previousHeld = new Vector4f();
	private static float previousPower;

	private LightingRenderer() {
	}

	private static RenderPipeline compositeVariant(String name, String... defines) {
		BindGroupLayout.Builder sky = BindGroupLayout.builder();
		if (java.util.Arrays.asList(defines).contains("CANDELA_SKY")) {
			sky.withUniform("SkySampler", UniformType.COMBINED_IMAGE_SAMPLER).withUniform("SkyAmbSampler", UniformType.COMBINED_IMAGE_SAMPLER);
		}
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/composite/" + name))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Candela.id("core/composite"))
			.withBindGroupLayout(BindGroupLayout.builder()
				.withUniform("Lighting", UniformType.UNIFORM_BUFFER)
				.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("ShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("BlockSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("LightSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("SurfaceSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("AlbedoSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("FarMaskSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("CloudDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("LightmapSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("SkyMapSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("AirSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("LampSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("BounceSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("EntitySampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("RayLightSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("RayShadowSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("RayMirrorSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("RayTintSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("FarFieldSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.build())
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(ColorTargetState.DEFAULT);
		if (java.util.Arrays.asList(defines).contains("CANDELA_SKY")) builder.withBindGroupLayout(sky.build());
		builder.withBindGroupLayout(CloudShade.layout());
		for (String define : defines) {
			builder.withShaderDefine(define);
		}
		return builder.build();
	}

	public static void blockChanged(BlockPos pos, BlockState before, BlockState after) {
		GEOMETRY.blockChanged(pos, before, after);
		CoverMap.blockChanged(pos);
		RayTracer.blockChanged(pos, before, after);
		if (volume != null) {
			volume.blockChanged(pos, before, after);
		}
	}

	public static void chunkChanged(int chunkX, int chunkZ) {
		GEOMETRY.markDirty(chunkX, chunkZ);
		RayTracer.chunkChanged(chunkX, chunkZ);
		if (volume != null) {
			volume.markColumnDirty(chunkX, chunkZ);
		}
	}

	public static int shadowRedraws() {
		return shadowMap == null ? 0 : shadowMap.redraws;
	}

	public static int geometryVersion() {
		return GEOMETRY.version();
	}

	public static int shadowQuads() {
		return GEOMETRY.columns().stream().mapToInt(column -> column.quads(0) + column.quads(1) + column.quads(2)).sum();
	}

	public static void setProjection(Matrix4f projection) {
		PROJECTION.set(projection);
	}

	public static void addToFrame(FrameGraphBuilder frame, LevelTargetBundle targets, LevelRenderState level, ChunkSectionsToRender terrain) {
		ParticleMarks.clear();
		if (Settings.enabled && Minecraft.getInstance().level != null) {
			float sunAngle = Math.round(level.skyRenderState.sunAngle / LIGHT_ANGLE_STEP) * LIGHT_ANGLE_STEP;
			Vector3f light = new Vector3f(-Mth.sin(sunAngle), Mth.cos(sunAngle), 0.0F);
			if (light.y < 0.0F) light.negate();
			FarTerrain.prepare(Minecraft.getInstance().level, level.cameraRenderState.pos, PROJECTION, level.cameraRenderState.viewRotationMatrix, light);
		}
		if (Minecraft.getInstance().level != null) {
			LightingView seen = LightingView.from(level.cameraRenderState.pos, PROJECTION, level.cameraRenderState.viewRotationMatrix);
			PhysicalSky.update(level, seen.eye, seen.worldToClip);
		}
		WaterPass.prepare(null);
		FogType fog = level.cameraRenderState.fogType;
		boolean submerged = fog == FogType.WATER && Feature.WATER.on();
		if (!Settings.enabled || Health.broken() || (fog != FogType.NONE && !submerged) || Minecraft.getInstance().level == null) {
			return;
		}
		if (Feature.WATER.on()) {
			WaterPass.prepare(terrain);
		}
		FramePass pass = frame.addPass("candela_lighting");
		targets.main = pass.readsAndWrites(targets.main);
		ResourceHandle<RenderTarget> main = targets.main;
		// With improved transparency the game keeps its clouds in a target of their own.
		// Without it the bundle holds a placeholder that the pass cannot read, so ask what the game asks.
		ResourceHandle<RenderTarget> clouds = Minecraft.getInstance().gameRenderer.useImprovedTransparency() ? targets.clouds : null;
		if (clouds != null) pass.reads(clouds);
		pass.executes(() -> {
			CloudDepth.gameTarget(clouds == null ? null : clouds.get());
			try {
				draw(main.get(), level, Minecraft.getInstance().level, terrain);
			} catch (RuntimeException e) {
				Health.failed(e);
			}
		});
	}

	/** Minecraft puts a translation in the projection during view bobbing. Unprojecting
	 * a point and normalizing it only gives a ray if the origin is the optical centre.
	 * Shift both the projection and world origin, preserving the game's exact clip coordinates. */
	record LightingView(Vec3 eye, Matrix4f worldToClip) {
		static LightingView from(Vec3 camera, Matrix4f projection, Matrix4f view) {
			Matrix4f clip = new Matrix4f(projection).mul(view);
			// The eye projects to (0, 0, z, 0) even with jitter and view roll.
			Matrix4f inverse = new Matrix4f(clip).invert();
			Vector3f offset = new Vector3f(inverse.m20(), inverse.m21(), inverse.m22()).div(inverse.m23());
			return new LightingView(camera.add(offset.x, offset.y, offset.z), clip.translate(offset));
		}
	}

	private static void draw(RenderTarget target, LevelRenderState state, ClientLevel level, ChunkSectionsToRender terrain) {
		FarTerrain.fieldView();
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela lighting", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, UBO_SIZE);
		}
		CameraRenderState camera = state.cameraRenderState;
		LightingView lighting = LightingView.from(camera.pos, PROJECTION, camera.viewRotationMatrix);
		resize();
		boolean gi = Feature.GI.on();
		MaterialAtlas atlas = MaterialAtlas.current();
		// Rays need to know what each pixel is made of.
		boolean rays = RayTracer.wanted() && atlas != null;
		boolean pbr = (Settings.pbr() || rays) && atlas != null;
		boolean relief = pbr && Settings.pbr() && Feature.PARALLAX.on() && atlas.heightBounds() != null;
		if (materials == null || (materials.original != null) != relief || pbr && (materials.width != target.width || materials.height != target.height)) {
			if (materials != null) {
				materials.close();
			}
			// A placeholder is enough until the feature is switched on.
			materials = pbr ? new MaterialPass(target.width, target.height, relief) : new MaterialPass(1, 1, false);
		}
		boolean sun = Feature.SHADOWS.on() && state.skyRenderState.skybox == DimensionType.Skybox.OVERWORLD;

		float sunAngle = Math.round(state.skyRenderState.sunAngle / LIGHT_ANGLE_STEP) * LIGHT_ANGLE_STEP;
		// Same orientation SkyRenderer uses: overhead at angle 0, travelling along the X axis.
		Vector3f light = new Vector3f(-Mth.sin(sunAngle), Mth.cos(sunAngle), 0.0F);
		boolean moon = light.y < 0.0F;
		if (moon) {
			light.negate();
		}

		int cloudQuality = Feature.CLOUDS.level();
		// Traced shadows stand in for the shadow map, which then counts as off.
		boolean clouded = (sun || rayLevel(Feature.RT_SHADOWS) > 0.0F && state.skyRenderState.skybox == DimensionType.Skybox.OVERWORLD) && !moon && cloudQuality >= Quality.HIGH.ordinal();
		CloudShade.prepare(clouded ? state.skyRenderState.rainBrightness * Mth.smoothstep(Math.clamp(light.y / 0.06F, 0.0F, 1.0F)) : 0.0F,
			0);
		ElementFrame.prepare(level, lighting.eye, light, target.height, PROJECTION, camera.fogType == FogType.WATER, GEOMETRY);

		SkyMap.update(level, camera.blockPos);
		SHADOW_TIME.begin();
		if (sun) {
			GEOMETRY.update(level, camera.pos, Mth.ceil(shadowMap.radius / 16.0F) + 1);
			shadowMap.draw(camera.pos, light, GEOMETRY);
		}
		SHADOW_TIME.end();
		ENTITY_TIME.begin();
		boolean raySun = rays && rayLevel(Feature.RT_SHADOWS) > 0.0F && state.skyRenderState.skybox == DimensionType.Skybox.OVERWORLD;
		entityShadows.draw(level, camera, sun || raySun ? light : null);
		ENTITY_TIME.end();

		boolean blocksCurrent = gi || Feature.TORCH_LIGHTS.on() || ParticlePass.needsVolume() || BloomPass.needsVolume()
			|| dev.candela.particle.Particles.active();
		if (blocksCurrent) {
			volume.update(level, camera.pos);
		}
		int torchCount;
		ubo.rotate();
		try (GpuBufferSlice.MappedView view = ubo.currentBuffer().map(false, true)) {
			torchCount = writeUniforms(Std140Builder.intoBuffer(view.data()), state, level, lighting, light, moon, sun, gi, pbr ? atlas.mips() : -1);
		}

		MATERIAL_TIME.begin();
		if (pbr) {
			materials.draw(target, terrain, atlas, ubo.currentBuffer());
		}
		MATERIAL_TIME.end();

		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GI_TIME.begin();
		if (gi) {
			// Keep the fractional remainder, but never double the GPU work after a hitch.
			long now = System.nanoTime();
			long period = Feature.GI.get() == Quality.LOW ? 2L * GI_STEP_NANOS : GI_STEP_NANOS;
			if (now - lastGiStep >= period) {
				lastGiStep = now - (now - lastGiStep) % period;
				propagate(nearest);
			}
		}
		GI_TIME.end();

		RAY_TIME.begin();
		if (rays) {
			GpuTextureView depth = target.getDepthTextureView();
			Upscaler.materials(materials.surface(), materials.albedo());
			RayTracer.draw(target, level, lighting.eye, lighting.worldToClip, light, ubo.currentBuffer(), materials.surface(), materials.albedo(),
				Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView(), volume.blocks(), volume.light(),
				WaterPass.ready() ? WaterPass.depthView() : depth, WaterPass.ready() ? WaterPass.surfaceView() : materials.albedo());
		} else {
			RayTracer.stop();
		}
		RAY_TIME.end();

		if (air == null || air.width != (target.width + 1) / 2 || air.height != (target.height + 1) / 2) {
			if (air != null) {
				air.close();
			}
			air = new AirPass((target.width + 1) / 2, (target.height + 1) / 2);
		}
		AIR_TIME.begin();
		int quality = volumetricLevel();
		if (state.skyRenderState.skybox != DimensionType.Skybox.OVERWORLD || camera.fogType == FogType.WATER) {
			quality = 0;
		}
		air.updateFog(quality, target, ubo.currentBuffer(), shadowMap.view(), entityShadows.view(), volume.light(), nearest,
			level, lighting.eye, lighting.worldToClip, light);
		if (quality > 0 || Feature.AO.on()) {
			air.draw(target, ubo.currentBuffer(), shadowMap.view(), entityShadows.view(), nearest);
		}
		if (gi && !pbr) {
			air.drawBounce(target, ubo.currentBuffer(), volume.blocks(), volume.light(), nearest);
		}
		if (torchCount > 0) {
			air.drawLamps(target, ubo.currentBuffer(), volume.blocks(), materials.surface(), nearest);
		}
		AIR_TIME.end();

		COMPOSITE_TIME.begin();
		radiance = hdrTarget(target, radiance, Settings.hdr);
		wetRadiance = hdrTarget(target, wetRadiance, Settings.hdr && WaterPass.ready());
		GpuTextureView lit = Settings.hdr ? radiance : target.getColorTextureView();
		composite(target, nearest, rays ? 2 : pbr ? 1 : 0, lit, PhysicalSky.ready() && camera.fogType != FogType.WATER);
		COMPOSITE_TIME.end();
		// Under the water: the scene stands in for its depth, or every speck below a surface would be cut away.
		ElementDraw.stage(ParticleElement.Stage.BEFORE_WATER, target, lit, ubo.currentBuffer(), target.getDepthTextureView(), volume, shadowMap.view());
		WATER_DRAW_TIME.begin();
		if (WaterPass.ready()) {
			if (!Settings.hdr) copyScene(target);
			lit = Settings.hdr ? wetRadiance : target.getColorTextureView();
			WaterPass.draw(target, ubo.currentBuffer(), Settings.hdr ? radiance : sceneView, shadowMap.view(), nearest, lit, volume.light());
		}
		WATER_DRAW_TIME.end();
		ParticlePass.draw(target, lit, ubo.currentBuffer(), shadowMap.view(), volume.light(), volume.blocks(), nearest);
		dev.candela.particle.Particles.frame(target, lit, colorLayout(), ubo.currentBuffer(), volume, shadowMap.view(),
			WaterPass.ready() ? WaterPass.depthView() : target.getDepthTextureView(), lighting.eye, level);
		ElementDraw.stage(ParticleElement.Stage.AFTER_WATER, target, lit, ubo.currentBuffer(),
			WaterPass.ready() ? WaterPass.depthView() : target.getDepthTextureView(), volume, shadowMap.view());
		RainPass.draw(target, lit, colorLayout(), ubo.currentBuffer(), WaterPass.ready() ? WaterPass.depthView() : target.getDepthTextureView(),
			Minecraft.getInstance().level, lighting.eye, state.skyRenderState.skybox == DimensionType.Skybox.OVERWORLD && camera.fogType != FogType.WATER);
		float daylight = moon || state.skyRenderState.skybox != DimensionType.Skybox.OVERWORLD ? 0.0F : Math.clamp(light.y / 0.3F, 0.0F, 1.0F) * skyExposure;
		BloomPass.draw(target, lit, lighting.worldToClip, light, daylight, rays,
			ubo.currentBuffer(), volume.blocks(), materials.surface(), materials.albedo(),
			lighting.eye, state.blockEntityRenderStates, blocksCurrent);
		EyeAdaptation.draw(target, lit, colorLayout(), ubo.currentBuffer(), target.getDepthTextureView(),
			WaterPass.ready() ? WaterPass.depthView() : target.getDepthTextureView(), nearest);
		if (Settings.hdr) HdrOutput.scene(lit);
		if (Settings.hdr) {
			try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
					.createRenderPass(() -> "Candela HDR resolve", RenderPassLayouts.COLOR_ONLY, target.getColorTextureView())) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(RESOLVE, pass.activeSubpass()));
				pass.setUniform("Lighting", ubo.currentBuffer());
				pass.setUniform("SceneSampler", lit, nearest);
				pass.draw(3, 1, 0, 0);
			}
		}
	}

	/** Creates or replaces whatever depends on a quality level. */
	private static void resize() {
		int level = Math.max(Feature.SHADOWS.level(), 1);
		int size = SHADOW_SIZES[level - 1];
		if (shadowMap == null || shadowMap.size != size) {
			if (shadowMap != null) {
				shadowMap.close();
			}
			shadowMap = new ShadowMap(size, level == 1 ? 64.0F : 96.0F);
		}
		int entitySize = level == 1 ? 1024 : level == 2 ? 2048 : 4096;
		if (entityShadows == null || entityShadows.size != entitySize) {
			if (entityShadows != null) {
				entityShadows.close();
			}
			entityShadows = new EntityShadows(entitySize);
		}
		int blocks = Feature.GI.level() >= Quality.HIGH.ordinal() ? 128 : 64;
		if (volume == null || volume.size != blocks) {
			if (volume != null) {
				volume.close();
			}
			volume = new LightVolume(blocks);
		}
	}

	/** Whether an entity gets a real shadow, so the game's dark circle under it is not needed. */
	public static boolean hasRealShadow(Entity entity) {
		return Settings.enabled && (Feature.SHADOWS.on() || rayLevel(Feature.RT_SHADOWS) > 0) && entityShadows != null && entityShadows.drawn > 0 && skyExposure > 0.5F && EntityShadows.kind(entity).on();
	}

	/** Called for every pipeline lookup. */
	public static RenderPipeline redirect(RenderPipeline pipeline) {
		return WaterPass.redirect(EntityShadows.redirect(pipeline));
	}

	public static int entitiesInShadowMap() {
		return entityShadows == null ? 0 : entityShadows.drawn;
	}

	private static void propagate(GpuSampler nearest) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Candela light propagation", LIGHT_LAYOUT, volume.nextLight())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(PROPAGATE, pass.activeSubpass()));
			pass.setUniform("Lighting", ubo.currentBuffer());
			pass.setUniform("BlockSampler", volume.blocks(), nearest);
			pass.setUniform("LightSampler", volume.light(), nearest);
			pass.setUniform("ShadowSampler", shadowMap.view(), nearest);
			pass.draw(3, 1, 0, 0);
		}
		volume.swap();
	}

	/** Copies what has been drawn so far into {@link #scene}. */
	private static void copyScene(RenderTarget target) {
		GpuTexture color = target.getColorTexture();
		if (scene == null || scene.getWidth(0) != target.width || scene.getHeight(0) != target.height || scene.getFormat() != color.getFormat()) {
			if (scene != null) {
				sceneView.close();
				scene.close();
			}
			scene = RenderSystem.getDevice().createTexture("Candela scene copy",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, color.getFormat(), target.width, target.height, 1, 1);
			sceneView = RenderSystem.getDevice().createTextureView(scene);
		}
		RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(color, scene, 0, 0, 0, 0, 0, target.width, target.height);
	}

	static RenderPassLayout colorLayout() {
		return Settings.hdr ? LIGHT_LAYOUT : RenderPassLayouts.COLOR_ONLY;
	}

	private static GpuTextureView hdrTarget(RenderTarget target, GpuTextureView view, boolean needed) {
		if (view != null && (!needed || view.texture().getWidth(0) != target.width || view.texture().getHeight(0) != target.height)) {
			view.close();
			view.texture().close();
			view = null;
		}
		if (!needed || view != null) return view;
		var device = RenderSystem.getDevice();
		return device.createTextureView(device.createTexture("Candela HDR",
			GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_SRC, GpuFormat.RGBA16_FLOAT, target.width, target.height, 1, 1));
	}

	private static void composite(RenderTarget target, GpuSampler nearest, int variant, GpuTextureView lit, boolean sky) {
		if (!Settings.hdr) copyScene(target);
		GpuTextureView cloudDepth = CloudDepth.view(target);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Candela lighting", colorLayout(), lit)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline((sky ? COMPOSITE_SKY : COMPOSITE)[variant], pass.activeSubpass()));
			if (sky) {
				pass.setUniform("SkySampler", PhysicalSky.view(), PhysicalSky.sampler());
				pass.setUniform("SkyAmbSampler", PhysicalSky.ambient(), nearest);
			}
			CloudShade.bind(pass);
			pass.setUniform("Lighting", ubo.currentBuffer());
			pass.setUniform("SceneSampler", Settings.hdr ? target.getColorTextureView() : sceneView, nearest);
			pass.setUniform("DepthSampler", target.getDepthTextureView(), nearest);
			pass.setUniform("CloudDepthSampler", cloudDepth, nearest);
			pass.setUniform("LightmapSampler", Minecraft.getInstance().gameRenderer.lightmap(), nearest);
			pass.setUniform("SkyMapSampler", SkyMap.view(), nearest);
			pass.setUniform("ShadowSampler", shadowMap.view(), nearest);
			pass.setUniform("BlockSampler", volume.blocks(), nearest);
			pass.setUniform("LightSampler", volume.light(), nearest);
			pass.setUniform("SurfaceSampler", materials.surface(), nearest);
			pass.setUniform("AlbedoSampler", materials.albedo(), nearest);
			pass.setUniform("AirSampler", air.result(), nearest);
			// Half-size bounce is only used without PBR. Reuse that binding for the original albedo.
			pass.setUniform("LampSampler", air.lamps(), nearest);
			pass.setUniform("BounceSampler", materials.original != null ? materials.original : air.bounce(), nearest);
			pass.setUniform("EntitySampler", entityShadows.view(), nearest);
			pass.setUniform("RayLightSampler", RayTracer.light(), nearest);
			pass.setUniform("RayShadowSampler", RayTracer.shadow(), nearest);
			pass.setUniform("RayMirrorSampler", RayTracer.mirror(), nearest);
			pass.setUniform("RayTintSampler", RayTracer.tint(), nearest);
			pass.setUniform("FarMaskSampler", FarTerrain.maskView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
			pass.setUniform("FarFieldSampler", FarTerrain.fieldView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
	}

	private static int writeUniforms(
		Std140Builder out, LevelRenderState state, ClientLevel level, LightingView lighting, Vector3f light, boolean moon, boolean sun, boolean gi, int materialMips
	) {
		CameraRenderState camera = state.cameraRenderState;
		DimensionType.Skybox skybox = state.skyRenderState.skybox;
		boolean overworld = skybox == DimensionType.Skybox.OVERWORLD;
		boolean endSky = skybox == DimensionType.Skybox.END;
		float skyMode = overworld ? 1.0F : endSky ? -1.0F : 0.0F;
		float clear = overworld ? state.skyRenderState.rainBrightness : 0.0F;
		// Fades both lights out at the horizon, which also hides the switch between sun and moon.
		float risen = Mth.smoothstep(Math.clamp((light.y - 0.02F) / 0.12F, 0.0F, 1.0F));
		float horizon = 1.0F - Math.clamp(light.y * 2.5F, 0.0F, 1.0F);
		Vector3f lightColor = moon
			? new Vector3f(0.10F, 0.13F, 0.20F)
			: new Vector3f(1.0F, 0.95F, 0.85F).lerp(new Vector3f(1.0F, 0.52F, 0.22F), horizon);
		// Low sun gives the best shafts, so its glow arrives well before its shadows reach full strength.
		if (!moon && PhysicalSky.ready()) PhysicalSky.sunColour(lightColor, light.y, lighting.eye.y);
		lightColor.mul(clear * Mth.smoothstep(Math.clamp(light.y / 0.06F, 0.0F, 1.0F)));

		// How much daylight reaches the camera. Haze and terrain shadows decide per pixel instead, from the sky map.
		int skyLight = level.getBrightness(LightLayer.SKY, camera.blockPos);
		// Slow and independent of the frame rate, so walking past a cave entrance does not make the haze pulse.
		long now = System.nanoTime();
		float step = 1.0F - (float) Math.exp(-Math.min(now - lastExposure, 1_000_000_000L) / 0.8E9);
		lastExposure = now;
		skyExposure = Mth.lerp(step, skyExposure, Math.clamp(skyLight / 5.0F, 0.0F, 1.0F));
		boolean submerged = camera.fogType == FogType.WATER;
		int airLevel = overworld && !submerged ? volumetricLevel() : 0;
		float volumetrics = airLevel > 0 ? Settings.volumetrics / 100.0F : 0.0F;
		// Ultra light has a plain haze of its own, whatever the volumetrics settings say.
		float density = !overworld ? 0.0F : !Settings.simulated() ? 0.0009F * (1.0F + 2.0F * (1.0F - clear))
			: (0.0012F + 0.0022F * horizon + (Feature.WEATHER.on() ? 0.0015F : 0.004F) * (1.0F - clear)) * volumetrics;
		boolean raySun = overworld && rayLevel(Feature.RT_SHADOWS) > 0.0F;
		float shadowStrength = sun || raySun ? (moon ? 0.35F : 0.62F) * clear * risen : 0.0F;

		Vector4f fog = camera.fogData.color;
		BlockPos origin = volume.origin();
		Vector4fc sunrise = state.skyRenderState.sunriseAndSunsetColor;
		float sunriseAmount = sunrise == null || !hazeOwnsSunrise() || !overworld ? 0.0F : sunrise.w() * (Mth.sin(state.skyRenderState.sunAngle) > 0.0F ? -1.0F : 1.0F)
			* sunriseClarity(clear, lighting.eye, level.getGameTime());
		skyReport = "eye y " + (int) lighting.eye.y + ", sky light " + skyLight + ", fog " + fog.x + " " + fog.y + " " + fog.z
			+ ", sky " + state.skyRenderState.skyColor + ", haze density " + density;
		boolean lamps = Feature.TORCH_LIGHTS.on() || rayLevel(Feature.RT_LIGHTS) > 0.0F;
		Vector4f held = lamps ? heldLight(level, camera) : new Vector4f(0.0F);
		float handPower = held.w > 0 ? Settings.heldStrength * 0.01F : 0;
		boolean changed = !previousHeld.equals(held) || previousPower != handPower;
		previousHeld.set(held);
		previousPower = handPower;
		float[] far = FarTerrain.maskUniform();
		Vector3fc sky = overworld && state.skyRenderState.skyColor != null ? state.skyRenderState.skyColor
			: endSky ? new Vector3f(Math.max(fog.x, 0.12F), Math.max(fog.y, 0.08F), Math.max(fog.z, 0.18F))
			: new Vector3f(fog.x, fog.y, fog.z);
		float moonFullness = state.skyRenderState.moonPhase == null ? 0.5F
			: 0.5F * (1.0F + Mth.cos((float) (state.skyRenderState.moonPhase.index() * Math.PI / 4.0)));
		float nightDome = clear * (0.25F + 0.75F * moonFullness) * Math.max(state.skyRenderState.starBrightness * 2.0F, 0.15F) + (1.0F - clear) * 0.18F;
		float skyExtra = overworld ? nightDome : endSky ? state.skyRenderState.endFlashIntensity : 0.0F;
		int limit = Feature.TORCH_LIGHTS.on() ? 4 + 4 * Feature.TORCH_LIGHTS.level() : 0;
		int emitters = volume.collectNearestEmitters(lighting.eye, TORCH_POS, TORCH_COLOR, Math.max(limit, ParticlePass.needsEmitters() ? 8 : 0));
		int torchCount = Math.min(limit, emitters);
		out.putMat4f(camera.viewRotationMatrix)
			.putMat4f(sun ? shadowMap.sampleMatrix(lighting.eye, GEOMETRY) : new Matrix4f())
			.putMat4f(new Matrix4f(lighting.worldToClip).invert())
			.putVec4(light.x, light.y, light.z, density)
			.putVec4(lightColor.x, lightColor.y, lightColor.z, 0.6F)
			.putVec4(fog.x, fog.y, fog.z, 1.0F)
			.putVec4((float) lighting.eye.y, 63.0F, 48.0F, skyMode)
			.putVec4(camera.fogData.renderDistanceStart, camera.fogData.renderDistanceEnd, Upscaler.currentJitterX(), Upscaler.currentJitterY())
			.putVec4(sun ? shadowMap.range() : 0.0F, shadowMap.texelSize(), shadowMap.depthPerBlock(), shadowStrength)
			.putVec4((float) (lighting.eye.x - origin.getX()), (float) (lighting.eye.y - origin.getY()), (float) (lighting.eye.z - origin.getZ()), gi ? 1.0F : 0.0F)
			.putVec4(Math.floorMod(origin.getX(), volume.size), Math.floorMod(origin.getY(), volume.size), Math.floorMod(origin.getZ(), volume.size), volume.size)
			.putVec4(held)
			// Mip count is -1 while PBR is off.
			.putVec4(materialMips, materials.width, materials.height, skyExposure)
			.putVec4(sky.x(), sky.y(), sky.z(), skyExtra)
			.putVec4(volumetrics, Feature.AO.on() ? 0.8F : 0.0F, Settings.bounceColor / 100.0F, airLevel)
			.putVec4(sunrise == null ? 0.0F : sunrise.x(), sunrise == null ? 0.0F : sunrise.y(), sunrise == null ? 0.0F : sunrise.z(), sunriseAmount)
			.putMat4f(entityShadows.sampleMatrix(lighting.eye))
			.putVec4(entityShadows.drawn > 0 ? entityShadows.radius : 0.0F, entityShadows.texelSize(), entityShadows.depthPerBlock(), materials.original != null ? Feature.PARALLAX.level() : 0)
			.putVec4(Math.max(Feature.SHADOWS.level() - 1, 1), AO_SAMPLES[Feature.AO.level()], AO_RADIUS[Feature.AO.level()], Feature.PT_LIGHTS.level())
			.putMat4f(lighting.worldToClip)
			.putVec4(Float.parseFloat(System.getProperty(WaveWind.CLOCK_PROPERTY, Float.toString((float) (System.nanoTime() / 1_000_000L % 3_600_000L) / 1000.0F))), WaterPass.ready() ? Feature.WATER.level() : 0.0F,
				(float) Mth.positiveModulo(lighting.eye.x, 4096.0), (float) Mth.positiveModulo(lighting.eye.z, 4096.0))
			.putVec4(rayLevel(Feature.RT_SHADOWS), rayLevel(Feature.RT_AO), rayLevel(Feature.RT_GI), rayLevel(Feature.RT_LIGHTS))
			.putVec4(rayLevel(Feature.RT_REFLECTIONS), rayLevel(Feature.PATH_TRACING), RayTracer.scale(), RayTracer.reach())
			.putVec4(far[0], far[1], far[2], far[3])
			.putVec4(torchCount, Feature.TORCH_LIGHTS.level(), Settings.pbr() ? 1.0F : 0.0F, Upscaler.active() ? 1.0F : 0.0F);
		for (int i = 0; i < 16; i++) {
			out.putVec4(TORCH_POS[i * 4], TORCH_POS[i * 4 + 1], TORCH_POS[i * 4 + 2], TORCH_POS[i * 4 + 3]);
		}
		for (int i = 0; i < 16; i++) {
			out.putVec4(TORCH_COLOR[i * 4], TORCH_COLOR[i * 4 + 1], TORCH_COLOR[i * 4 + 2], TORCH_COLOR[i * 4 + 3]);
		}
		out.putVec4(Settings.hdr ? 1 : 0, Settings.exposure * 0.01F, handPower, changed ? 1 : 0);
		if (held.w > 0) out.putVec4(handPosition(lighting.eye, camera));
		else out.putVec4(0, 0, 0, 0);
		boolean hardware = Settings.traceShafts && RayTracer.wanted() && materialMips >= 0 && RayTracer.reach() > 0;
		int shafts = airLevel > 0 && Settings.shaftRange > 0 && Settings.shaftStrength > 0 ? Feature.GOD_RAYS.level() : 0;
		out.putVec4(shafts, shafts > 0 ? Settings.shaftStrength * 0.01F : 0, Settings.shaftRange, hardware && shafts > 0 ? 1 : 0);
		WaterPass.medium(out, level, lighting.eye, submerged);
		ParticlePass.prepare(out, level, lighting.eye, submerged, emitters);
		WEATHER.write(out, level, lighting.eye, overworld && !submerged, airLevel);
		float[] field = FarTerrain.fieldUniform(lighting.eye);
		out.putVec4(field[0], field[1], field[2], field[3]);
		WaveWind.write(out, level, lighting.eye);
		out.putVec4(EyeAdaptation.update(overworld ? skyLight : 15), EyeAdaptation.knee(), 0.0F, 0.0F);
		// Sky pixels take the surface's haze colour, also seen from a cave.
		Vector3f skyHaze = dev.candela.world.SurfaceSky.skyHaze(fog);
		out.putVec4(skyHaze.x, skyHaze.y, skyHaze.z, overworld && FarTerrain.skyShift() > 0.05F ? state.skyRenderState.sunAngle : -1.0F);
		EyeAdaptation.sight(out, camera, rayLevel(Feature.PATH_TRACING) > 0.0F);
		float[] curve = FarTerrain.horizon();
		out.putVec4(curve[0], curve[1], curve[2], curve[3]);
		return torchCount;
	}

	private static String skyReport = "";

	/** What last decided the colour of the sky, for the caves test. */
	public static String skyReport() {
		return skyReport;
	}

	/** Path tracing does the work of all the others; PT_LIGHTS also activates ray-traced lamps. */
	private static float rayLevel(Feature feature) {
		if (!RayTracer.wanted()) {
			return 0.0F;
		}
		int level = Math.max(feature.level(), Feature.PATH_TRACING.level());
		if (feature == Feature.RT_LIGHTS) {
			level = Math.max(level, Feature.PT_LIGHTS.level());
		}
		return level;
	}

	/** Rain and a closed sky hide the low sun, so the haze takes on none of its colour then. */
	private static float sunriseClarity(float clear, Vec3 eye, long time) {
		float cover = Math.max(LocalWeather.sample(WeatherMap.LOW, eye.x, eye.z, time), LocalWeather.sample(WeatherMap.MID, eye.x, eye.z, time));
		return clear * (1.0F - Math.clamp(cover, 0.0F, 1.0F));
	}

	private static int volumetricLevel() {
		return !Settings.simulated() || Settings.volumetrics == 0 ? 0 : Feature.VOLUMETRIC_QUALITY.level();
	}

	/** Whether the haze colours the sunrise, instead of the game tinting everything by where the player looks. */
	public static boolean hazeOwnsSunrise() {
		return Settings.enabled && (volumetricLevel() > 0 || RayTracer.wanted() || PhysicalSky.active());
	}

	/** Anchor the emitter to the player even in third person. */
	private static Vector4f handPosition(Vec3 eye, CameraRenderState camera) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) return new Vector4f();
		boolean offhand = emission(player.getOffhandItem()) > emission(player.getMainHandItem());
		boolean left = (player.getMainArm() == net.minecraft.world.entity.HumanoidArm.LEFT) ^ offhand;
		Vec3 anchor = Minecraft.getInstance().options.getCameraType().isFirstPerson() ? camera.pos : player.getEyePosition();
		Vec3 delta = anchor.subtract(eye);
		float yaw = player.getYRot() * Mth.DEG_TO_RAD;
		float side = left ? 0.29F : -0.29F;
		return new Vector4f((float) delta.x + side * Mth.cos(yaw) - 0.22F * Mth.sin(yaw), (float) delta.y - 0.27F,
			(float) delta.z + side * Mth.sin(yaw) + 0.22F * Mth.cos(yaw), 0.34F);
	}

	private static int emission(ItemStack stack) {
		return stack.getItem() instanceof BlockItem item ? item.getBlock().defaultBlockState().getLightEmission() : 0;
	}

	/** Colour and reach of whatever glowing block the player is holding. */
	private static Vector4f heldLight(ClientLevel level, CameraRenderState camera) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null || player.isSpectator() || Settings.heldStrength == 0) {
			return new Vector4f(0.0F, 0.0F, 0.0F, 0.0F);
		}
		BlockState brightest = null;
		for (ItemStack stack : new ItemStack[] {player.getMainHandItem(), player.getOffhandItem()}) {
			if (stack.getItem() instanceof BlockItem item) {
				BlockState block = item.getBlock().defaultBlockState();
				if (block.getLightEmission() > (brightest == null ? 0 : brightest.getLightEmission())) {
					brightest = block;
				}
			}
		}
		return brightest == null ? new Vector4f(0.0F, 0.0F, 0.0F, 0.0F)
			: new Vector4f(LightVolume.emissionColor(level, camera.blockPos, brightest), LightVolume.emitterReach(brightest.getLightEmission()));
	}
}
