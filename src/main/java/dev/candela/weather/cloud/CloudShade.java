package dev.candela.weather.cloud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.weather.SkyWind;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.stream.DoubleStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * The cloud shade map for shaders ({@code candela:cloud_shade.glsl}) and for the CPU: its texture, sampler and uniform
 * values. It is made again on the cloud worker whenever a deck's mesh changes. Render thread only.
 */
public final class CloudShade {
	public static final String UNIFORM = "CloudShade";
	public static final String SAMPLER = "CloudShadeSampler";
	/** Three vec4: see the include. */
	public static final int BYTES = 48;
	/** The opacity a mesh column's style stands for, as the cloud shader draws it. */
	private static final float[] ALPHA = {0.22F, 0.46F, 0.60F, 0.55F, 0.7F, 0.85F, 1, 1};

	/** For tests: all sun. */
	public static boolean off;
	private static float amount;
	private static int steps;
	private static GpuTextureView frameView;
	private static @Nullable CloudShadeMap map;
	private static @Nullable Future<CloudShadeMap> job;
	private static CloudBuild.@Nullable Built[] builtFrom = new CloudBuild.Built[0];
	private static @Nullable SkyWind wind;
	private static boolean stale = true;
	private static double milliseconds;

	private static @Nullable GpuTexture texture;
	private static @Nullable GpuTextureView view;
	private static @Nullable MappableRingBuffer ubo;

	private CloudShade() {
	}

	/** Once a frame while the local clouds are drawn: takes a finished map and asks for the next. */
	static void update(CloudDeckState[] decks, SkyWind from, double time, double cloudY) {
		wind = from;
		collect();
		if (job != null) return;
		CloudBuild.Built[] shown = Arrays.stream(decks).map(state -> state.visible ? state.shown : null)
			.toArray(CloudBuild.Built[]::new);
		if (Arrays.equals(shown, builtFrom, (a, b) -> a == b ? 0 : 1)) return;
		builtFrom = shown;
		job = request(shown, from, time, cloudY);
	}

	/** A map of the simulated sky's clouds, placed in the frame the low wind carries. False while one is being made. */
	static boolean take(SkyWind from, double x, double z, double reach, java.util.function.Supplier<List<CloudShadeMap.Cloud>> clouds) {
		wind = from;
		collect();
		if (job != null) return false;
		builtFrom = new CloudBuild.Built[0];
		float lean = lean();
		job = CloudScheduler.WORKER.submit(() -> {
			long start = System.nanoTime();
			CloudShadeMap built = CloudShadeMap.build(x, z, reach, clouds.get(), lean);
			milliseconds = (System.nanoTime() - start) / 1.0e6;
			return built;
		});
		return true;
	}

	/** How far towards the sun a ray to it goes for each block it climbs. */
	private static float lean() {
		var client = Minecraft.getInstance();
		if (client.level == null) return 0;
		CloudLight light = CloudLight.now(CloudQuality.LOW, client.getDeltaTracker().getGameTimeDeltaPartialTick(false));
		return light.sunX() / Math.max(light.sunY(), 0.15F);
	}

	/** Whether the sun has moved so far that the shade lies some blocks off. */
	static boolean turned() {
		return job == null && map != null && Math.abs(lean() - map.lean()) > 0.06F;
	}

	/** Takes a finished map while no new one is wanted. */
	static void poll() {
		collect();
	}

	private static @Nullable Future<CloudShadeMap> request(CloudBuild.Built[] shown, SkyWind wind, double time, double cloudY) {
		CloudBuild.Built low = Arrays.stream(shown).filter(b -> b != null && b.from().layer() == CloudLayer.LOW).findFirst()
			.orElse(null);
		if (low == null) return null;
		double lowX = wind.offsetX(CloudLayer.LOW.wind(), time), lowZ = wind.offsetZ(CloudLayer.LOW.wind(), time);
		double[] shift = Arrays.stream(shown).flatMapToDouble(built -> built == null ? DoubleStream.of(0, 0)
			: DoubleStream.of(wind.offsetX(built.from().layer().wind(), time) - lowX,
				wind.offsetZ(built.from().layer().wind(), time) - lowZ)).toArray();
		double x = (double) low.from().hubX() * CloudPattern.BASE_CELL, z = (double) low.from().hubZ() * CloudPattern.BASE_CELL;
		double reach = (low.from().radius() - 1) * (double) CloudBuild.cell(CloudLayer.LOW, low.from().quality());
		return CloudScheduler.WORKER.submit(() -> {
			long start = System.nanoTime();
			List<CloudShadeMap.Cloud> clouds = new ArrayList<>();
			for (int i = 0; i < shown.length; i++) {
				if (shown[i] != null) cells(shown[i], shift[i * 2], shift[i * 2 + 1], cloudY, clouds);
			}
			CloudShadeMap built = CloudShadeMap.build(x, z, reach, clouds);
			milliseconds = (System.nanoTime() - start) / 1.0e6;
			return built;
		});
	}

	/** Each column of a deck's mesh as a piece of cloud. High and middle cloud is thinner than it is drawn. */
	private static void cells(CloudBuild.Built built, double shiftX, double shiftZ, double cloudY, List<CloudShadeMap.Cloud> out) {
		CloudLayer layer = built.from().layer();
		float weight = layer == CloudLayer.LOW ? 1 : layer == CloudLayer.MID ? 0.6F : 0.25F;
		float rise = (float) (cloudY + layer.rise());
		for (CloudPattern.Grid grid : built.grids()) {
			int side = grid.side(), size = grid.cell();
			for (int at = 0; at < grid.mask().length; at++) {
				if (!grid.filled(at)) continue;
				double x = (double) (grid.originX() + at % side - grid.radius()) * size + shiftX;
				double z = (double) (grid.originZ() + at / side - grid.radius()) * size + shiftZ;
				out.add(new CloudShadeMap.Cloud(x, z, size, rise + grid.base()[at], rise + grid.top()[at],
					(grid.density()[at] & 15) / 15.0F, ALPHA[grid.style()[at] & 7] * weight));
			}
		}
	}

	private static void collect() {
		if (job == null || !job.isDone()) return;
		try {
			map = job.get();
			stale = true;
		} catch (ExecutionException e) {
			Candela.LOGGER.warn("Cloud shade map failed", e.getCause());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		job = null;
	}

	static void release() {
		if (job != null) job.cancel(false);
		job = null;
		map = null;
		wind = null;
		builtFrom = new CloudBuild.Built[0];
		if (texture != null) {
			view.close();
			texture.close();
			view = null;
			texture = null;
		}
		if (ubo != null) ubo.close();
		ubo = null;
		stale = true;
	}

	/** To add to a pipeline that includes the shader. */
	public static BindGroupLayout layout() {
		return BindGroupLayout.builder().withUniform(UNIFORM, UniformType.UNIFORM_BUFFER).withUniform(SAMPLER, UniformType.COMBINED_IMAGE_SAMPLER).build();
	}

	/** The map's texture; all sun while there are no local clouds. Call outside any render pass. */
	public static GpuTextureView view() {
		if (texture == null) {
			texture = RenderSystem.getDevice().createTexture("Candela cloud shade",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RG8_UNORM, CloudShadeMap.SIDE,
				CloudShadeMap.SIDE, 1, 1);
			view = RenderSystem.getDevice().createTextureView(texture);
			stale = true;
		}
		if (stale) upload();
		return view;
	}

	private static void upload() {
		ByteBuffer pixels = MemoryUtil.memAlloc(CloudShadeMap.SIDE * CloudShadeMap.SIDE * 2);
		try {
			if (map == null) MemoryUtil.memSet(pixels, 255);
			else pixels.put(map.texels()).flip();
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, pixels, 0, 0, 0, 0, CloudShadeMap.SIDE,
				CloudShadeMap.SIDE);
		} finally {
			MemoryUtil.memFree(pixels);
		}
		stale = false;
	}

	public static GpuSampler sampler() {
		return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
	}

	/** This frame's uniform block. Call once a frame, outside any render pass. */
	public static GpuBufferSlice uniforms() {
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela cloud shade", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, BYTES);
		}
		ubo.rotate();
		try (var mapped = ubo.currentBuffer().map(false, true)) {
			write(mapped.data());
		}
		return ubo.currentBuffer().slice();
	}

	/**
	 * Takes this frame's map and values. Call once a frame outside any render pass, before the passes that {@link #bind}.
	 *
	 * @param daylight how much clouds count: 0 at night, in full rain and below High quality
	 * @param raySteps steps of the far rays
	 */
	public static void prepare(float daylight, int raySteps) {
		amount = daylight;
		steps = raySteps;
		frameView = view();
		uniforms();
	}

	/** Binds what {@link #prepare} took. */
	public static void bind(RenderPass pass) {
		bind(pass, ubo.currentBuffer().slice(), frameView);
	}

	public static GpuBuffer buffer() {
		return ubo.currentBuffer();
	}

	public static GpuTextureView frameView() {
		return frameView;
	}

	/** The uniform values alone, for a caller with its own buffer. Positions in the shader are relative to the camera. */
	public static void write(ByteBuffer out) {
		Minecraft client = Minecraft.getInstance();
		if (map == null || wind == null || client.level == null) {
			// No clouds: the average is all sun and so is the texture.
			out.putFloat(0).putFloat(0).putFloat(0).putFloat(1).putFloat(0).putFloat(1).putFloat(0).putFloat(0);
			out.putFloat(0).putFloat(0).putFloat(0).putFloat(0);
			return;
		}
		Vec3 camera = client.gameRenderer.mainCamera().position();
		float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		double time = client.level.getGameTime() + (double) partial;
		CloudLight light = CloudLight.now(CloudQuality.LOW, partial);
		out.putFloat((float) (camera.x - wind.offsetX(CloudLayer.LOW.wind(), time) - map.originX()))
			.putFloat((float) (camera.z - wind.offsetZ(CloudLayer.LOW.wind(), time) - map.originZ()))
			.putFloat(1.0F / CloudShadeMap.SPAN).putFloat(map.average())
			.putFloat(light.sunX()).putFloat(light.sunY()).putFloat((float) camera.y).putFloat(map.height())
			.putFloat(off ? 0 : amount).putFloat(steps).putFloat(0).putFloat(0);
	}

	/** Binds both, after {@link #view} and {@link #uniforms} were taken outside the pass. */
	public static void bind(RenderPass pass, GpuBufferSlice uniforms, GpuTextureView shade) {
		pass.setUniform(UNIFORM, uniforms);
		pass.setUniform(SAMPLER, shade, sampler());
	}

	/** The share of the sun reaching a world position, 1 with no local clouds. The same value the shader finds. */
	public static float at(double x, double y, double z) {
		Minecraft client = Minecraft.getInstance();
		if (map == null || wind == null || client.level == null) return 1;
		float partial = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		double time = client.level.getGameTime() + (double) partial;
		CloudLight light = CloudLight.now(CloudQuality.LOW, partial);
		double lean = light.sunX() / Math.max(light.sunY(), 0.15F);
		double px = x - wind.offsetX(CloudLayer.LOW.wind(), time), pz = z - wind.offsetZ(CloudLayer.LOW.wind(), time);
		// The squares lie in the plane of the usual height: see CloudShadeMap.
		px += lean * Math.max(map.height() - y, 0);
		double rise = map.heightAt(px, pz) - y;
		if (rise <= 0) return 1;
		float near = map.inside(px, pz) * CloudKind.smooth((light.sunY() - 0.02F) / 0.1F);
		float share = map.average() + (map.at(px, pz) - map.average()) * near;
		return 1 + (share - 1) * (float) Math.min(1, rise / 16);
	}

	/** The map now in use, null without one. */
	public static @Nullable CloudShadeMap map() {
		return map;
	}

	/** How long the last map took on the worker. */
	public static double buildMilliseconds() {
		return milliseconds;
	}
}
