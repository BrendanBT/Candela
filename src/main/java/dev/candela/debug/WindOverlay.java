package dev.candela.debug;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.render.GpuTimer;
import dev.candela.render.Upscaler;
import dev.candela.render.WaterPass;
import dev.candela.weather.local.LocalWind;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/** Draws the wind streaks and arrows over the finished world, under the hand and the HUD. Only with the debug screen on. */
public final class WindOverlay {
	private static final int SEGMENTS = 1024;
	private static final int SIZE = 64 + 16 + 16 + SEGMENTS * 2 * 16;
	private static final int GREY = 0x909090;
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/wind_overlay"))
		.withVertexShader(Candela.id("core/wind_overlay"))
		.withFragmentShader(Candela.id("core/wind_overlay"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("WindOverlay", UniformType.UNIFORM_BUFFER)
			.withUniform("DepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("WaterDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withCull(false)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.build();

	/** For tests: everything but the pass on the GPU. */
	public static boolean testHidden;
	/** Client thread time of the overlay, for the tests. */
	public static long cpuNanos, worstNanos;
	public static int frames;
	public static final GpuTimer GPU = new GpuTimer();

	private static final Matrix4f PROJECTION = new Matrix4f(), VIEW_PROJECTION = new Matrix4f();
	private static @Nullable MappableRingBuffer ubo;
	private static long last;
	private static int count;
	private static boolean failed;

	private WindOverlay() {
	}

	/** The level's projection without the upscaler's shift. */
	public static void projection(Matrix4f projection) {
		PROJECTION.set(projection);
	}

	static void spent(long nanos) {
		cpuNanos += nanos;
		worstNanos = Math.max(worstNanos, nanos);
	}

	public static void draw(RenderTarget target, Matrix4fc view, Vec3 camera) {
		if (!WeatherDebug.on() || failed) return;
		Minecraft client = Minecraft.getInstance();
		if (!Settings.enabled || client.level == null || client.gui.hud.isHidden() || !LocalWind.active()) return;
		long start = System.nanoTime();
		try {
			double dt = last == 0 || client.isPaused() ? 0 : Math.clamp((start - last) / 1.0e9, 0, 0.05);
			last = start;
			WindStreaks.update(dt, camera.x, camera.y, camera.z);
			WindMarks.update(client.level);
			write(target, view, camera);
			if (!testHidden && count > 0) pass(target);
			frames++;
		} catch (RuntimeException e) {
			failed = true;
			Candela.LOGGER.error("The wind overlay failed and is off until the game restarts", e);
		}
		spent(System.nanoTime() - start);
	}

	private static void write(RenderTarget target, Matrix4fc view, Vec3 camera) {
		if (ubo == null) ubo = new MappableRingBuffer(() -> "Candela wind overlay", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
		ubo.rotate();
		count = 0;
		try (var map = ubo.currentBuffer().map(false, true)) {
			Std140Builder out = Std140Builder.intoBuffer(map.data())
				.putMat4f(PROJECTION.mul(view, VIEW_PROJECTION))
				.putVec4(target.width, target.height, Math.abs(PROJECTION.m11()) * target.height / 2, target.height / 1080.0F)
				.putVec4(Minecraft.getInstance().getWindow().getGuiScale(), 0, 0, 0);
			streaks(out, camera);
			marks(out, camera);
		}
	}

	/** One line from a to b, both relative to the camera. */
	private static void segment(Std140Builder out, double ax, double ay, double az, double bx, double by, double bz, int colour, double alpha) {
		if (count == SEGMENTS) return;
		out.putVec4((float) ax, (float) ay, (float) az, colour & 0xFFFFFF);
		out.putVec4((float) bx, (float) by, (float) bz, (float) alpha);
		count++;
	}

	private static void streaks(Std140Builder out, Vec3 camera) {
		for (int i = 0; i < WindStreaks.SLOTS; i++) {
			double alpha = WindStreaks.alpha[i];
			if (alpha <= 0) continue;
			double vx = WindStreaks.vx[i], vy = WindStreaks.vy[i], vz = WindStreaks.vz[i];
			double x = WindStreaks.x[i] - camera.x, y = WindStreaks.y[i] - camera.y, z = WindStreaks.z[i] - camera.z;
			segment(out, x - vx * 0.4, y - vy * 0.4, z - vz * 0.4, x, y, z, MotionView.speedColour(Math.sqrt(vx * vx + vy * vy + vz * vz)), alpha);
		}
	}

	/** A shaft with two head strokes as long as the wind is strong, or a dot where there is none. Marks add 2 to alpha. */
	private static void marks(Std140Builder out, Vec3 camera) {
		double alpha = 2 + 0.95;
		for (WindMarks.Found mark : WindMarks.shown) {
			double x = mark.x - camera.x, y = mark.y - camera.y, z = mark.z - camera.z;
			double speed = Math.sqrt(mark.vx * mark.vx + mark.vy * mark.vy + mark.vz * mark.vz);
			if (speed < 0.2) {
				segment(out, x, y, z, x, y, z, GREY, alpha);
				continue;
			}
			double dx = mark.vx / speed, dy = mark.vy / speed, dz = mark.vz / speed;
			double length = Math.min(0.15 * speed, 1.8), head = Math.max(0.3 * length, 0.08);
			double tx = x + dx * length, ty = y + dy * length, tz = z + dz * length;
			// Across the arrow and the line of sight.
			double sx = dy * tz - dz * ty, sy = dz * tx - dx * tz, sz = dx * ty - dy * tx;
			double side = Math.sqrt(sx * sx + sy * sy + sz * sz);
			side = side > 1.0e-6 ? 0.6 * head / side : 0;
			int colour = MotionView.speedColour(speed);
			segment(out, x, y, z, tx, ty, tz, colour, alpha);
			double bx = tx - dx * head, by = ty - dy * head, bz = tz - dz * head;
			segment(out, tx, ty, tz, bx + sx * side, by + sy * side, bz + sz * side, colour, alpha);
			segment(out, tx, ty, tz, bx - sx * side, by - sy * side, bz - sz * side, colour, alpha);
		}
	}

	private static void pass(RenderTarget target) {
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		GpuTextureView depth = Upscaler.worldDepth(target);
		GpuTextureView water = WaterPass.depthView();
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass(() -> "Candela wind overlay", RenderPassLayouts.COLOR_ONLY, target.getColorTextureView())) {
			GPU.begin(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("WindOverlay", ubo.currentBuffer());
			pass.setUniform("DepthSampler", depth, nearest);
			pass.setUniform("WaterDepthSampler", water != null ? water : depth, nearest);
			pass.draw(6 * count, 1, 0, 0);
			GPU.end(pass);
		}
	}
}
