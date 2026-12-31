package dev.candela.rt;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.candela.weather.cloud.CloudShade;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.gpu.GpuCapabilities;
import dev.candela.render.Upscaler;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkPhysicalDeviceAccelerationStructurePropertiesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;

/**
 * Real rays for shadows, ambient occlusion, bounce light, lamps, reflections and path tracing. Works out the light at every pixel
 * from a few random rays, blends that with earlier frames and smooths what noise is left. The composite then uses the result
 * in place of its own estimates.
 */
public final class RayTracer {
	private static final int UBO_SIZE = new Std140SizeCalculator().putMat4f().putVec4().putVec4().putVec4().get();
	private static final int FORMAT = VK12.VK_FORMAT_R16G16B16A16_SFLOAT;
	private static final int UBO = VK12.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
	private static final int DATA = VK12.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
	private static final int IMAGE = VK12.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
	private static final List<String> TRACE_SAMPLERS = List.of("DepthSampler", "SurfaceSampler", "AlbedoSampler", "AtlasSampler", "BlockSampler", "LightSampler",
		"WaterDepthSampler", "WaterSampler", "FarFieldSampler", "CloudShadeSampler");
	private static final Feature[] RAY_FEATURES = new Feature[] {Feature.RT_SHADOWS, Feature.RT_AO, Feature.RT_GI, Feature.RT_LIGHTS, Feature.RT_REFLECTIONS, Feature.PT_LIGHTS, Feature.PATH_TRACING};
	private static final int[] RADIUS = {4, 4, 6, 8};

	private static @Nullable Boolean supported;
	private static @Nullable RayTracer current;

	/** What the composite reads. A single pixel while nothing is traced. */
	private static @Nullable Output output;

	private record Output(GpuTexture light, GpuTexture shadow, GpuTexture mirror, GpuTextureView lightView, GpuTextureView shadowView, GpuTextureView mirrorView, GpuTextureView shafts,
			GpuTexture tint, GpuTextureView tintView) {
		static Output create(int width, int height) {
			GpuTexture[] textures = new GpuTexture[4];
			for (int i = 0; i < 4; i++) {
				textures[i] = RenderSystem.getDevice().createTexture("Candela rays", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA16_FLOAT, width, height, 1, 1);
			}
			GpuTexture visibility = RenderSystem.getDevice().createTexture("Candela sun visibility",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA16_FLOAT, (width + 3) / 4, (height + 3) / 4, 1, 1);
			return new Output(textures[0], textures[1], textures[2], RenderSystem.getDevice().createTextureView(textures[0]),
				RenderSystem.getDevice().createTextureView(textures[1]), RenderSystem.getDevice().createTextureView(textures[2]), RenderSystem.getDevice().createTextureView(visibility),
				textures[3], RenderSystem.getDevice().createTextureView(textures[3]));
		}

		void close() {
			this.lightView.close();
			this.shadowView.close();
			this.mirrorView.close();
			this.tintView.close();
			this.tint.close();
			this.light.close();
			this.shadow.close();
			this.mirror.close();
			this.shafts.close();
			this.shafts.texture().close();
		}
	}

	private final Vk vk;
	private final RayScene scene;
	private final Vk.Buffer[] uniforms = new Vk.Buffer[Vk.FRAMES];
	private final Vk.Pipeline trace;
	/** Tracing under the physical sky, built when first asked for. */
	private Vk.Pipeline skyTrace;
	private final Vk.Pipeline blend;
	private final Vk.Pipeline smooth;
	/** Light, shadow and guide as traced; then the same three of the last two frames, blended; then two of light and shadow to smooth in. */
	private Vk.Image shafts;
	private final Vk.Image[] images = new Vk.Image[19];
	private int width;
	private int height;
	private int turn;
	private int frames;
	private boolean historyReady;
	private final Matrix4f lastWorldToClip = new Matrix4f();
	private final Vector3f lastLightDir = new Vector3f(0.0F, 1.0F, 0.0F);
	private int lastModeKey = -1;
	private boolean lastRaw;
	private Vec3 lastCamera = Vec3.ZERO;
	private @Nullable ClientLevel lastLevel;

	private static final int[] TRACE_BINDINGS = {UBO, UBO, KHRAccelerationStructure.VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR, DATA, DATA, DATA, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, UBO};

	private RayTracer(VulkanDevice device) {
		this.vk = new Vk(device, true);
		int alignment;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkPhysicalDeviceAccelerationStructurePropertiesKHR structures = VkPhysicalDeviceAccelerationStructurePropertiesKHR.calloc(stack).sType$Default();
			VK12.vkGetPhysicalDeviceProperties2(device.vkDevice().getPhysicalDevice(), VkPhysicalDeviceProperties2.calloc(stack).sType$Default().pNext(structures));
			alignment = Math.max(structures.minAccelerationStructureScratchOffsetAlignment(), 1);
		}
		this.scene = new RayScene(this.vk, alignment);
		for (int i = 0; i < Vk.FRAMES; i++) {
			this.uniforms[i] = this.vk.buffer(UBO_SIZE, VK12.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, true);
		}
		this.trace = this.vk.pipeline("trace", TRACE_BINDINGS,
			TRACE_SAMPLERS, List.of(), 0);
		this.blend = this.vk.pipeline("blend", new int[] {UBO, UBO, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE}, List.of("DepthSampler"), List.of(), 0);
		this.smooth = this.vk.pipeline("smooth", new int[] {UBO, UBO, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE, IMAGE}, List.of("DepthSampler"), List.of(), 4);
	}

	public static boolean supported() {
		if (supported == null) {
			supported = GpuCapabilities.detect().rayTracing();
		}
		return supported;
	}

	public static boolean wanted() {
		return supported() && (Feature.RT_SHADOWS.on() || Feature.RT_AO.on() || Feature.RT_GI.on() || Feature.RT_LIGHTS.on() || Feature.RT_REFLECTIONS.on()
			|| Feature.PT_LIGHTS.on() || Feature.PATH_TRACING.on());
	}

	private static int highest() {
		int level = 0;
		for (Feature feature : RAY_FEATURES) {
			level = Math.max(level, feature.level());
		}
		return level;
	}

	/** Full size pixels per traced pixel, along each side. */
	public static int scale() {
		return Upscaler.rayReconstruction() || highest() >= 3 || Feature.PATH_TRACING.level() >= 2 ? 1 : 2;
	}

	/** How far from the camera the world is known to rays, in blocks. 0 while nothing is traced. */
	public static float reach() {
		return current == null || !wanted() ? 0.0F : current.scene.reach;
	}

	public static void blockChanged(BlockPos pos, BlockState before, BlockState after) {
		if (current != null) {
			current.scene.blockChanged(pos, before, after);
		}
	}

	public static void chunkChanged(int chunkX, int chunkZ) {
		if (current != null) {
			for (int x = -1; x <= 1; x++) {
				for (int z = -1; z <= 1; z++) {
					if (x == 0 || z == 0) {
						current.scene.markDirty(chunkX + x, chunkZ + z);
					}
				}
			}
		}
	}

	public static GpuTextureView light() {
		return ready().lightView;
	}

	public static GpuTextureView shadow() {
		return ready().shadowView;
	}

	public static GpuTextureView mirror() {
		return ready().mirrorView;
	}

	/** The colour of the surfaces around each pixel, for coloured bounce light. */
	public static GpuTextureView tint() {
		return ready().tintView;
	}

	public static GpuTextureView shafts() {
		return ready().shafts;
	}

	private static Output ready() {
		if (output == null) {
			output = Output.create(1, 1);
		}
		return output;
	}

	/** Columns still missing, for tests. */
	public static String state() {
		return current == null ? "off" : current.scene.columns() + " columns, " + current.scene.pending() + " pending, " + current.scene.quads + " quads, "
			+ (current.scene.bytes >> 20) + " MB, " + current.scene.lampCount + " lamps, reach " + current.scene.reach;
	}

	/** Frees the world's structures and the traced images when the last ray traced feature is switched off. */
	public static void stop() {
		if (current == null) {
			return;
		}
		if (current.scene.columns() > 0) {
			current.scene.clear();
			current.scene.reach = 0.0F;
			current.historyReady = false;
		}
		current.releaseImages();
	}

	/** Zero size makes the next {@link #resize} build them again. Frees are deferred past the frames in flight. */
	private void releaseImages() {
		if (this.width == 0) {
			return;
		}
		for (int i = 0; i < this.images.length; i++) {
			this.vk.free(this.images[i]);
			this.images[i] = null;
		}
		this.vk.free(this.shafts);
		this.shafts = null;
		if (output != null) {
			output.close();
			output = null;
		}
		this.width = 0;
		this.height = 0;
		this.historyReady = false;
	}

	public static void draw(RenderTarget target, ClientLevel level, Vec3 camera, Matrix4fc worldToClip, Vector3fc lightDir, GpuBuffer lighting, GpuTextureView surface, GpuTextureView albedo,
			GpuTextureView atlas, GpuTextureView blocks, GpuTextureView lightGrid, GpuTextureView waterDepth, GpuTextureView water) {
		if (current == null) {
			try {
				current = new RayTracer(GpuCapabilities.vulkanDevice());
			} catch (RuntimeException e) {
				// Lighting goes on without rays.
				Candela.LOGGER.error("Ray tracing is not available", e);
				supported = false;
				return;
			}
		}
		current.record(target, level, camera, worldToClip, lightDir, lighting, surface, albedo, atlas, blocks, lightGrid, waterDepth, water);
	}

	private void resize(VkCommandBuffer commands, int width, int height) {
		if (this.width == width && this.height == height) {
			return;
		}
		this.width = width;
		this.height = height;
		for (int i = 0; i < this.images.length; i++) {
			this.vk.free(this.images[i]);
			this.images[i] = this.vk.image(commands, width, height, FORMAT);
		}
		if (output != null) {
			output.close();
		}
		output = Output.create(width, height);
		this.vk.free(this.shafts);
		this.shafts = this.vk.image(commands, (width + 3) / 4, (height + 3) / 4, FORMAT);
		this.historyReady = false;
	}

	private void record(RenderTarget target, ClientLevel level, Vec3 camera, Matrix4fc worldToClip, Vector3fc lightDir, GpuBuffer lighting, GpuTextureView surface, GpuTextureView albedo,
			GpuTextureView atlas, GpuTextureView blocks, GpuTextureView lightGrid, GpuTextureView waterDepth, GpuTextureView water) {
		int frame = this.vk.nextFrame();
		VkCommandBuffer commands = this.vk.encoder().allocateAndBeginTransientCommandBuffer();
		Vk.barrier(commands);
		int scale = scale();
		this.resize(commands, (target.width + scale - 1) / scale, (target.height + scale - 1) / scale);
		this.scene.update(commands, frame, level, camera, RADIUS[Math.min(highest(), 3)]);
		boolean raw = Upscaler.rayReconstruction();
		int modeKey = Feature.RT_SHADOWS.level()
			| Feature.RT_AO.level() << 3
			| Feature.RT_GI.level() << 6
			| Feature.RT_LIGHTS.level() << 9
			| Feature.RT_REFLECTIONS.level() << 12
			| Feature.PT_LIGHTS.level() << 15
			| Feature.PATH_TRACING.level() << 18
			| Feature.GI.level() << 21
			| (Settings.pbr() ? 1 << 24 : 0)
			| Feature.TORCH_LIGHTS.level() << 25;
		if (level != this.lastLevel || camera.distanceToSqr(this.lastCamera) > 64.0
				|| modeKey != this.lastModeKey || raw != this.lastRaw || this.lastLightDir.dot(lightDir) < 0.995F) {
			this.historyReady = false;
		}
		this.lastLevel = level;
		this.lastModeKey = modeKey;
		this.lastRaw = raw;
		this.lastLightDir.set(lightDir);
		this.frames = (this.frames + 1) % 65536;
		BlockPos grid = this.scene.gridOrigin;
		int passes = highest() == 1 ? 3 : 4;
		Std140Builder.intoBuffer(this.uniforms[frame].mapped().duplicate().order(java.nio.ByteOrder.nativeOrder()))
			.putMat4f(this.lastWorldToClip)
			.putVec4((float) (camera.x - this.lastCamera.x), (float) (camera.y - this.lastCamera.y), (float) (camera.z - this.lastCamera.z), this.frames)
			.putVec4((float) (grid.getX() - camera.x), (float) (grid.getY() - camera.y), (float) (grid.getZ() - camera.z), this.scene.lampCount)
			.putVec4(this.historyReady ? 1.0F : 0.0F, passes, raw ? 10.0F : 48.0F, 0.0F);

		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GpuSampler mipped = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true);
		long rays = this.uniforms[frame].handle();
		this.turn ^= 1;
		// 0 to 2: traced, 3: mirror, 4 to 6 and 7 to 9: blended light, shadow and guide, 10 to 13: smoothing,
		// 14: traced tint, 15 and 16: blended tint, 17 and 18: its smoothing.
		Vk.Image guide = this.images[this.turn == 0 ? 6 : 9];
		Vk.Image light = this.images[this.turn == 0 ? 4 : 7];
		Vk.Image shadow = this.images[this.turn == 0 ? 5 : 8];
		Vk.Image oldLight = this.images[this.turn == 0 ? 7 : 4];
		Vk.Image oldShadow = this.images[this.turn == 0 ? 8 : 5];
		Vk.Image oldGuide = this.images[this.turn == 0 ? 9 : 6];
		boolean sky = dev.candela.render.PhysicalSky.ready();
		if (sky && this.skyTrace == null) {
			List<String> samplers = new java.util.ArrayList<>(TRACE_SAMPLERS);
			samplers.add("SkySampler");
			samplers.add("SkyAmbSampler");
			this.skyTrace = this.vk.pipeline("trace", TRACE_BINDINGS, samplers, List.of("CANDELA_SKY"), 0);
		}
		try (Vk.Bindings bindings = this.vk.new Bindings(sky ? this.skyTrace : this.trace, sky ? 25 : 23)) {
			bindings.uniform(lighting).uniform(rays).scene(this.scene.top()).storage(this.scene.records(frame)).storage(this.scene.lamps).storage(this.scene.cells)
				.image(this.images[0]).image(this.images[1]).image(guide).image(this.images[3]).image(this.shafts).image(this.images[14]).uniform(CloudShade.buffer())
				.texture(target.getDepthTextureView(), nearest).texture(surface, nearest).texture(albedo, nearest).texture(atlas, mipped).texture(blocks, nearest)
				.texture(lightGrid, nearest).texture(waterDepth, nearest).texture(water, nearest)
				.texture(dev.candela.distant.FarTerrain.fieldView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR))
				.texture(CloudShade.frameView(), CloudShade.sampler());
			if (sky) bindings.texture(dev.candela.render.PhysicalSky.view(), dev.candela.render.PhysicalSky.sampler())
				.texture(dev.candela.render.PhysicalSky.ambient(), nearest);
			bindings.dispatch(commands, this.width, this.height);
		}
		// Always run temporal blending so 1-2 spp Monte Carlo noise is stabilized even before Ray Reconstruction;
		// spatial smoothing is still skipped when Ray Reconstruction is active.
		Vk.Image tint = this.images[this.turn == 0 ? 15 : 16];
		try (Vk.Bindings bindings = this.vk.new Bindings(this.blend, 14)) {
			bindings.uniform(lighting).uniform(rays).image(this.images[0]).image(this.images[1]).image(guide).image(oldLight).image(oldShadow).image(oldGuide).image(light).image(shadow)
				.image(this.images[14]).image(this.images[this.turn == 0 ? 16 : 15]).image(tint)
				.texture(target.getDepthTextureView(), nearest).dispatch(commands, this.width, this.height);
		}
		Vk.Image fromLight = light;
		Vk.Image fromShadow = shadow;
		Vk.Image fromTint = tint;
		for (int pass = 0; pass < (raw ? 0 : passes); pass++) {
			Vk.Image toLight = this.images[10 + (pass & 1) * 2];
			Vk.Image toShadow = this.images[11 + (pass & 1) * 2];
			Vk.Image toTint = this.images[17 + (pass & 1)];
			try (Vk.Bindings bindings = this.vk.new Bindings(this.smooth, 10)) {
				bindings.uniform(lighting).uniform(rays).image(fromLight).image(fromShadow).image(guide).image(toLight).image(toShadow).image(fromTint).image(toTint)
					.texture(target.getDepthTextureView(), nearest).dispatch(commands, this.width, this.height, 1 << pass);
			}
			fromLight = toLight;
			fromShadow = toShadow;
			if (pass < 2) fromTint = toTint;    // smooth.comp leaves the tint alone after that
		}
		Output out = ready();
		this.vk.copy(commands, fromLight, out.light);
		this.vk.copy(commands, fromShadow, out.shadow);
		this.vk.copy(commands, this.images[3], out.mirror);
		if (Feature.RT_GI.on() && !Feature.PATH_TRACING.on()) this.vk.copy(commands, fromTint, out.tint);    // as composite.fsh reads it
		if (Settings.traceShafts && Feature.GOD_RAYS.on()) this.vk.copy(commands, this.shafts, out.shafts.texture());
		Vk.barrier(commands);
		Vk.check(VK12.vkEndCommandBuffer(commands), "commands");
		this.vk.encoder().execute(commands);
		this.lastWorldToClip.set(worldToClip);
		this.lastCamera = camera;
		this.historyReady = true;
	}
}
