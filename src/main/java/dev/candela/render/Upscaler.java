package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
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
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.Upscaling;
import dev.candela.mixin.RenderTargetAccessor;
import dev.candela.rt.RayTracer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/**
 * Lets the game draw the world into a smaller picture and rebuilds it at full size. Every frame looks at slightly different spots
 * within each pixel, and earlier frames are carried along with the camera, so detail adds up over time. The hand, text and menus
 * are drawn afterwards at full size.
 */
public final class Upscaler {
	private static final int UBO_SIZE = new Std140SizeCalculator().putMat4f().putMat4f().putVec4().putVec4().putVec4().putVec4().get();
	private static final RenderPassLayout HISTORY_LAYOUT = RenderPassLayout.simple("Candela upscaled", GpuFormat.RGBA16_FLOAT);
	private static final RenderPipeline REBUILD = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/upscale"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/upscale"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Upscale", UniformType.UNIFORM_BUFFER)
			.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("HistorySampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();
	private static final RenderPipeline SHARPEN = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/sharpen"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/sharpen"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Upscale", UniformType.UNIFORM_BUFFER)
			.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private static final RenderPassLayout MOTION_LAYOUT = RenderPassLayout.simple("Candela motion", GpuFormat.RG16_FLOAT);
	private static final RenderPassLayout COLOR_LAYOUT = RenderPassLayout.simple("Candela guide", GpuFormat.RGBA8_UNORM);
	private static final RenderPipeline MOTION = guide("MOTION");
	private static final RenderPassLayout DEPTH_LAYOUT = RenderPassLayout.simple("Candela depth copy", GpuFormat.R32_FLOAT);
	private static final RenderPipeline FLIPPED_MOTION = guide("MOTION", "FLIPPED");
	private static final RenderPipeline FLIPPED_DEPTH = guide("DEPTH", "FLIPPED");
	private static final RenderPipeline FLIPPED_COPY = guide("COPY", "FLIPPED");
	private static final RenderPipeline LINEAR = guide("LINEAR");
	private static final RenderPipeline DIFFUSE = guide("DIFFUSE");
	private static final RenderPipeline SPECULAR = guide("SPECULAR");
	private static final RenderPipeline NORMALS = guide("NORMALS");

	public static final GpuTimer TIME = new GpuTimer();

	/** The game's own textures while ours stand in for them. */
	private record Original(int width, int height, @Nullable GpuTexture color, @Nullable GpuTextureView colorView, @Nullable GpuTexture depth, @Nullable GpuTextureView depthView) {
	}

	private static @Nullable Original original;
	private static @Nullable GpuTextureView surface;
	private static @Nullable GpuTextureView albedo;
	private static boolean allowedNow;
	/** For tests: the direction the vendors expect the shift in. */
	public static float jitterSign = 1.0F;
	private static @Nullable Upscaler current;
	private static @Nullable MappableRingBuffer ubo;
	private static @Nullable GpuTexture copy;
	private static @Nullable GpuTextureView copyView;
	private static int outlineWidth;
	private static int outlineHeight;
	private static int gameWidth;
	private static int gameHeight;
	private static int frame;
	private static boolean drawingLevel;
	private static float samplerBias;
	private static float jitterX;
	private static float jitterY;
	private static final Matrix4f PROJECTION = new Matrix4f();

	private final int width;
	private final int height;
	private final int fullWidth;
	private final int fullHeight;
	private final GpuTexture color;
	private final GpuTextureView colorView;
	private final GpuTexture depth;
	private final GpuTextureView depthView;
	private final GpuTexture[] history = new GpuTexture[2];
	private final GpuTextureView[] historyViews = new GpuTextureView[2];
	private int turn;
	private boolean historyReady;
	private final Matrix4f lastWorldToClip = new Matrix4f();
	private Vec3 lastCamera = Vec3.ZERO;
	private long lastTime;
	private float milliseconds;
	/** Movement; linear colour, diffuse and mirror colour and normals for Ray Reconstruction. Made when first needed. */
	private final GpuTextureView[] guides = new GpuTextureView[5];
	/** Ring-buffered movement, depth and world picture for frame generation so in-flight frames never overwrite active inputs. */
	private final GpuTextureView[][] fgGuides = new GpuTextureView[4][3];
	private int fgTurn;
	private int lastMethod;

	private Upscaler(int width, int height, int fullWidth, int fullHeight, GpuFormat colorFormat, GpuFormat depthFormat) {
		this.width = width;
		this.height = height;
		this.fullWidth = fullWidth;
		this.fullHeight = fullHeight;
		int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST;
		this.color = RenderSystem.getDevice().createTexture("Candela small world", usage, colorFormat, width, height, 1, 1);
		this.colorView = RenderSystem.getDevice().createTextureView(this.color);
		this.depth = RenderSystem.getDevice().createTexture("Candela small depth", usage, depthFormat, width, height, 1, 1);
		this.depthView = RenderSystem.getDevice().createTextureView(this.depth);
		for (int i = 0; i < 2; i++) {
			this.history[i] = RenderSystem.getDevice().createTexture("Candela upscaled", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA16_FLOAT, fullWidth, fullHeight, 1, 1);
			this.historyViews[i] = RenderSystem.getDevice().createTextureView(this.history[i]);
		}
	}

	private static RenderPipeline guide(String... defines) {
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/guide_" + String.join("_", defines).toLowerCase(java.util.Locale.ROOT)))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Candela.id("core/guide"))
			.withBindGroupLayout(BindGroupLayout.builder()
				.withUniform("Upscale", UniformType.UNIFORM_BUFFER)
				.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("SurfaceSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform("AlbedoSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.build())
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(ColorTargetState.DEFAULT);
		for (String define : defines) {
			builder.withShaderDefine(define);
		}
		return builder.build();
	}

	/** Whether DLSS cleans up path tracing in this frame. Then the light must reach it unsmoothed. */
	public static boolean rayReconstruction() {
		return allowedNow && Settings.enabled && Settings.rayReconstruction && Feature.PATH_TRACING.on() && RayTracer.supported()
			&& (VendorUpscaler.available() & VendorUpscaler.RAY_RECONSTRUCTION) != 0;
	}

	public static boolean active() {
		return current != null;
	}

	/** The depth the world of this frame was drawn with, which is smaller than the target while upscaling. */
	public static GpuTextureView worldDepth(RenderTarget target) {
		return current != null ? current.depthView : target.getDepthTextureView();
	}

	public static float currentJitterX() {
		return current != null ? jitterX : 0.0F;
	}

	public static float currentJitterY() {
		return current != null ? jitterY : 0.0F;
	}

	static void materials(GpuTextureView newSurface, GpuTextureView newAlbedo) {
		surface = newSurface;
		albedo = newAlbedo;
	}

	private GpuTextureView drawGuide(int index, GpuFormat format, RenderPassLayout layout, RenderPipeline pipeline) {
		if (this.guides[index] == null) {
			this.guides[index] = RenderSystem.getDevice().createTextureView(RenderSystem.getDevice().createTexture("Candela guide", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT,
				format, this.width, this.height, 1, 1));
		}
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela guide", layout, this.guides[index])) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
			pass.setUniform("Upscale", ubo.currentBuffer());
			pass.setUniform("SceneSampler", this.colorView, nearest);
			pass.setUniform("DepthSampler", this.depthView, nearest);
			pass.setUniform("SurfaceSampler", index < 1 || index > 4 ? this.colorView : surface, nearest);
			pass.setUniform("AlbedoSampler", index < 1 || index > 4 ? this.colorView : albedo, nearest);
			pass.draw(3, 1, 0, 0);
		}
		return this.guides[index];
	}

	private GpuTextureView drawFgGuide(int ring, int slot, GpuFormat format, RenderPassLayout layout, RenderPipeline pipeline, GpuTextureView from, int width, int height) {
		if (this.fgGuides[ring][slot] == null) {
			this.fgGuides[ring][slot] = RenderSystem.getDevice().createTextureView(RenderSystem.getDevice().createTexture("Candela fg guide",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT, format, width, height, 1, 1));
		}
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela fg guide", layout, this.fgGuides[ring][slot])) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
			pass.setUniform("Upscale", ubo.currentBuffer());
			pass.setUniform("SceneSampler", from, nearest);
			pass.setUniform("DepthSampler", this.depthView, nearest);
			pass.setUniform("SurfaceSampler", this.colorView, nearest);
			pass.setUniform("AlbedoSampler", this.colorView, nearest);
			pass.draw(3, 1, 0, 0);
		}
		return this.fgGuides[ring][slot];
	}

	private boolean vendor(int method, Matrix4fc view, GpuTextureView target) {
		boolean guided = method == VendorUpscaler.RAY_RECONSTRUCTION;
		GpuTextureView motion = this.drawGuide(0, GpuFormat.RG16_FLOAT, MOTION_LAYOUT, MOTION);
		GpuTextureView linear = guided ? this.drawGuide(1, GpuFormat.RGBA16_FLOAT, HISTORY_LAYOUT, LINEAR) : this.colorView;
		GpuTextureView diffuse = guided ? this.drawGuide(2, GpuFormat.RGBA8_UNORM, COLOR_LAYOUT, DIFFUSE) : null;
		GpuTextureView specular = guided ? this.drawGuide(3, GpuFormat.RGBA8_UNORM, COLOR_LAYOUT, SPECULAR) : null;
		GpuTextureView normals = guided ? this.drawGuide(4, GpuFormat.RGBA16_FLOAT, HISTORY_LAYOUT, NORMALS) : null;
		return VendorUpscaler.draw(method, new VendorUpscaler.Frame(linear, this.depthView, motion, target, diffuse, specular, normals, jitterX * jitterSign, jitterY * jitterSign, this.milliseconds,
			fov(), Math.max(mode().ordinal() - 1, 0), !this.historyReady, view, PROJECTION));
	}

	private static float fov() {
		return 2.0F * (float) Math.atan(1.0 / Math.abs(PROJECTION.m11()));
	}

	private static Upscaling mode() {
		Upscaling mode = FramePacing.quality();
		return mode == Upscaling.OFF && (rayReconstruction() || FrameGeneration.active()) ? Upscaling.NATIVE : mode;
	}

	private void close() {
		VendorUpscaler.stop();
		for (GpuTextureView view : this.guides) {
			if (view != null) {
				view.close();
				view.texture().close();
			}
		}
		for (GpuTextureView[] ring : this.fgGuides) {
			for (GpuTextureView view : ring) {
				if (view != null) {
					view.close();
					view.texture().close();
				}
			}
		}
		this.colorView.close();
		this.color.close();
		this.depthView.close();
		this.depth.close();
		for (int i = 0; i < 2; i++) {
			this.historyViews[i].close();
			this.history[i].close();
		}
	}

	/** Shifts the picture by less than a pixel. Called with the level's projection, before {@link #begin}. */
	public static Matrix4f jitter(Matrix4f projection, RenderTarget target, boolean allowed) {
		PROJECTION.set(projection);
		allowedNow = allowed;
		FramePacing.world(allowed);
		Upscaling mode = mode();
		if (!allowed || !Settings.enabled || mode == Upscaling.OFF) {
			if (current != null) {
				current.close();
				current = null;
			}
			return projection;
		}
		int width = Math.max(Math.round(target.width * mode.scale), 1);
		int height = Math.max(Math.round(target.height * mode.scale), 1);
		if (current == null || current.width != width || current.height != height || current.fullWidth != target.width || current.fullHeight != target.height) {
			if (current != null) {
				current.close();
			}
			current = new Upscaler(width, height, target.width, target.height, target.getColorTexture().getFormat(), target.getDepthTexture().getFormat());
		}
		// Enough different spots that every full size pixel gets looked at a few times.
		int length = Math.max(Math.round(8.0F / (mode.scale * mode.scale)), 8);
		frame = (frame + 1) % length;
		jitterX = halton(frame + 1, 2) - 0.5F;
		jitterY = halton(frame + 1, 3) - 0.5F;
		return new Matrix4f().translation(2.0F * jitterX / width, 2.0F * jitterY / height, 0.0F).mul(projection);
	}

	private static float halton(int index, int base) {
		float result = 0.0F;
		float part = 1.0F;
		while (index > 0) {
			part /= base;
			result += part * (index % base);
			index /= base;
		}
		return result;
	}

	/** For samplers made while the level is drawn, which is only the one for terrain. The others exist since the game started. */
	public static float textureBias() {
		return drawingLevel ? samplerBias : 0.0F;
	}

	/** Puts the smaller picture in place of the game's. */
	public static void begin(RenderTarget target) {
		int width = current == null ? target.width : current.width;
		int height = current == null ? target.height : current.height;
		// Outlines of glowing mobs are drawn against the world's depth, so they have to have its size.
		if (gameWidth != target.width || gameHeight != target.height) {
			gameWidth = outlineWidth = target.width;
			gameHeight = outlineHeight = target.height;
		}
		if (outlineWidth != width || outlineHeight != height) {
			outlineWidth = width;
			outlineHeight = height;
			Minecraft.getInstance().levelRenderer.resize(width, height);
		}
		drawingLevel = true;
		float bias = (float) (Math.log((double) width / target.width) / Math.log(2.0));
		if (Math.abs(bias - samplerBias) > 0.01F) {
			samplerBias = bias;
			Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.shouldResetChunkLayerSampler = true;
		}
		if (current == null) {
			return;
		}
		RenderTargetAccessor access = (RenderTargetAccessor) target;
		original = new Original(target.width, target.height, target.getColorTexture(), target.getColorTextureView(), target.getDepthTexture(), target.getDepthTextureView());
		target.width = width;
		target.height = height;
		access.candela$setColor(current.color);
		access.candela$setColorView(current.colorView);
		access.candela$setDepth(current.depth);
		access.candela$setDepthView(current.depthView);
	}

	/** Gives the game its textures back, with the rebuilt picture in them. */
	public static void end(RenderTarget target, Matrix4fc viewRotation, Vec3 camera) {
		drawingLevel = false;
		if (original == null) {
			if (Settings.enabled && (Settings.sharpness() > 0 || Settings.vignette + Settings.grain + Settings.aberration > 0)) {
				TIME.begin();
				sharpen(target);
				TIME.end();
			} else if (copy != null) {
				closeCopy();
			}
			return;
		}
		if (copy != null) {
			closeCopy();
		}
		RenderTargetAccessor access = (RenderTargetAccessor) target;
		target.width = original.width;
		target.height = original.height;
		access.candela$setColor(original.color);
		access.candela$setColorView(original.colorView);
		access.candela$setDepth(original.depth);
		access.candela$setDepthView(original.depthView);
		original = null;
		TIME.begin();
		current.rebuild(target, viewRotation, camera);
		TIME.end();
	}

	private static void closeCopy() {
		copyView.close();
		copy.close();
		copy = null;
		copyView = null;
	}

	private static MappableRingBuffer nextUniforms() {
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela upscale", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, UBO_SIZE);
		}
		ubo.rotate();
		return ubo;
	}

	/** Without upscaling: only sharpens what the game drew. */
	private static void sharpen(RenderTarget target) {
		if (copy != null && (copy.getWidth(0) != target.width || copy.getHeight(0) != target.height)) {
			closeCopy();
		}
		if (copy == null) {
			copy = RenderSystem.getDevice().createTexture("Candela unsharpened", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, target.getColorTexture().getFormat(), target.width, target.height, 1, 1);
			copyView = RenderSystem.getDevice().createTextureView(copy);
		}
		RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(target.getColorTexture(), copy, 0, 0, 0, 0, 0, target.width, target.height);
		try (GpuBufferSlice.MappedView mapped = nextUniforms().currentBuffer().map(false, true)) {
			Matrix4f none = new Matrix4f();
			Std140Builder.intoBuffer(mapped.data()).putMat4f(none).putMat4f(none).putVec4(0.0F, 0.0F, 0.0F, 0.0F)
				.putVec4(target.width, target.height, target.width, target.height)
				.putVec4(0.0F, 0.0F, Settings.sharpness() / 100.0F, 0.0F)
				.putVec4(lens());
		}
		drawSharpened(target, copyView);
	}

	private static org.joml.Vector4f lens() {
		return new org.joml.Vector4f(Settings.vignette * 0.01F, Settings.grain * 0.01F, Settings.aberration * 0.01F,
			(System.nanoTime() / 16_666_667L) & 1023);
	}

	private static void drawSharpened(RenderTarget target, GpuTextureView from) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela sharpen", RenderPassLayouts.COLOR_ONLY, target.getColorTextureView())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(SHARPEN, pass.activeSubpass()));
			pass.setUniform("Upscale", ubo.currentBuffer());
			pass.setUniform("SceneSampler", from, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
	}

	private void builtIn() {
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GpuSampler linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela upscale", HISTORY_LAYOUT, this.historyViews[this.turn])) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(REBUILD, pass.activeSubpass()));
			pass.setUniform("Upscale", ubo.currentBuffer());
			pass.setUniform("SceneSampler", this.colorView, nearest);
			pass.setUniform("DepthSampler", this.depthView, nearest);
			pass.setUniform("HistorySampler", this.historyViews[this.turn ^ 1], linear);
			pass.draw(3, 1, 0, 0);
		}
	}

	private void rebuild(RenderTarget target, Matrix4fc view, Vec3 camera) {
		Matrix4f worldToClip = new Matrix4f(PROJECTION).mul(view);
		long now = System.nanoTime();
		this.milliseconds = Math.clamp((now - this.lastTime) / 1.0E6F, 0.1F, 200.0F);
		this.lastTime = now;
		int method = rayReconstruction() && surface != null ? VendorUpscaler.RAY_RECONSTRUCTION : Settings.upscaleMethod().bit;
		if (method != this.lastMethod) {
			this.lastMethod = method;
			this.historyReady = false;
			if (method == 0) {
				VendorUpscaler.stop();
			}
		}
		if (camera.distanceToSqr(this.lastCamera) > 256.0) {
			this.historyReady = false;
		}
		try (GpuBufferSlice.MappedView mapped = nextUniforms().currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(mapped.data())
				.putMat4f(new Matrix4f(worldToClip).invert())
				.putMat4f(this.lastWorldToClip)
				.putVec4((float) (camera.x - this.lastCamera.x), (float) (camera.y - this.lastCamera.y), (float) (camera.z - this.lastCamera.z), this.historyReady ? 1.0F : 0.0F)
				.putVec4(this.width, this.height, this.fullWidth, this.fullHeight)
				.putVec4(jitterX, jitterY, Settings.sharpness() / 100.0F, method == VendorUpscaler.RAY_RECONSTRUCTION ? 1.0F : 0.0F)
				.putVec4(lens());
		}
		this.turn ^= 1;
		if (method == 0 || !this.vendor(method, view, this.historyViews[this.turn])) {
			this.builtIn();
		}
		drawSharpened(target, this.historyViews[this.turn]);
		if (FrameGeneration.active() && (!FrameGeneration.dlss() || Minecraft.getInstance().gui.screen() == null && !Minecraft.getInstance().isPaused())) {
			this.fgTurn = (this.fgTurn + 1) & 3;
			GpuTextureView motion = this.drawFgGuide(this.fgTurn, 0, GpuFormat.RG16_FLOAT, MOTION_LAYOUT, FLIPPED_MOTION, this.colorView, this.width, this.height);
			GpuTextureView depth = this.drawFgGuide(this.fgTurn, 1, GpuFormat.R32_FLOAT, DEPTH_LAYOUT, FLIPPED_DEPTH, this.colorView, this.width, this.height);
			GpuTextureView world = this.drawFgGuide(this.fgTurn, 2, GpuFormat.RGBA8_UNORM, COLOR_LAYOUT, FLIPPED_COPY, target.getColorTextureView(), this.fullWidth, this.fullHeight);
			Matrix4f previous = this.lastWorldToClip;
			if (FrameGeneration.dlss()) {
				previous = this.historyReady ? new Matrix4f(this.lastWorldToClip)
					.translate((float) (camera.x - this.lastCamera.x), (float) (camera.y - this.lastCamera.y), (float) (camera.z - this.lastCamera.z))
					.mul(new Matrix4f(worldToClip).invert()) : new Matrix4f();
			}
			FrameGeneration.prepare(depth, motion, world, jitterX, -jitterY, this.milliseconds, fov(), !this.historyReady, camera, view, PROJECTION, previous);
		}
		this.lastWorldToClip.set(worldToClip);
		this.lastCamera = camera;
		this.historyReady = true;
	}
}
