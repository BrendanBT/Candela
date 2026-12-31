package dev.candela.weather.cloud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.Candela;
import dev.candela.weather.SkyWind;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.light.CloudLightVolume;
import dev.candela.weather.light.SpanSource;
import dev.candela.weather.span.SkyFrame;
import dev.candela.weather.span.SimulatedSource;
import dev.candela.weather.span.SpanMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * The simulated sky on screen: one morphing mesh per wind, made again on the cloud worker for each pair of keyframes.
 * A mesh shows its later keyframe exactly when the next one takes over at the same picture. Render thread only.
 */
public final class SpanClouds {
	private static final SpanGroup[] GROUPS = SpanGroup.values();
	private static final CloudPass[] PASSES = {new CloudPass(true), new CloudPass(true), new CloudPass(true)};

	/** One pair of keyframes meshed: the meshes and where each sits. */
	private record Sky(SimulatedSource.Keys keys, CloudMesher.Mesh[] meshes, int[] originX, int[] originZ, int[] moveX, int[] moveZ,
			int radius, boolean blocks, SkyWind wind, double milliseconds) {
	}

	/** The blocks of each group, kept from keyframe to keyframe. The worker's. */
	private static SpanBlocks[] blocks = fresh();

	private static SpanBlocks[] fresh() {
		long seed = dev.candela.weather.LocalWeather.seed();
		return new SpanBlocks[] {new SpanBlocks(SpanGroup.HIGH, seed), new SpanBlocks(SpanGroup.MID, seed), new SpanBlocks(SpanGroup.LOW, seed)};
	}

	private static @Nullable Future<Sky> job;
	private static @Nullable Sky arriving, shown;
	private static boolean active, inside;
	private static int uploading;
	private static float cloudHeight, fogged;
	private static double above;
	private static @Nullable GpuBufferSlice light;
	private static int bolt;
	private static double struck = -100, boltX, boltZ, updateMilliseconds;

	private SpanClouds() {
	}

	/** The time the sky was first drawn, -1 before. */
	private static double born = -1;

	/** True once there is a simulated sky to draw. */
	static boolean prepare(int color, CloudQuality quality, boolean flat, float height, Vec3 camera, double time, float partial) {
		SimulatedSource.Keys keys = AtmosphereFeed.keys();
		SkyWind wind = dev.candela.weather.LocalWeather.wind();
		if (keys == null || wind == null) {
			if (active || job != null) release();
			return false;
		}
		cloudHeight = height;
		upload();
		request(keys, wind, quality, height, camera.y);
		active = shown != null;
		if (!active) return false;
		float target = SpanSky.inside(camera, time);
		fogged += Math.clamp(target - fogged, -0.02F, 0.02F);
		inside = fogged > 0.02F;
		above = camera.y - height;
		// The first sky comes in over a second.
		if (born < 0 || time < born) born = time;
		int alpha = (int) ((color >>> 24) * Math.min(1, (time - born) / 20));
		color = color & 0xFFFFFF | alpha << 24;
		float weight = weight(shown.keys, time);
		light(camera, time);
		for (int i = 0; i < GROUPS.length; i++) frame(i, color, quality, camera, time, weight, partial);
		return true;
	}

	/** Feeds the light volume and takes this frame's block. Outside any render pass. */
	private static void light(Vec3 camera, double time) {
		SkyFrame latest = AtmosphereFeed.source() instanceof SimulatedSource simulated ? simulated.latest() : null;
		long start = System.nanoTime();
		CloudLightVolume.update(latest == null ? null : SpanSource.of(latest.spans()), CloudScheduler.WORKER);
		updateMilliseconds = (System.nanoTime() - start) / 1.0e6;
		lightning(camera, time);
		light = CloudLightVolume.uniforms();
	}

	/** A bolt lights the tower above it, fading over some ticks. */
	private static void lightning(Vec3 camera, double time) {
		for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
			if (entity instanceof LightningBolt && entity.getId() != bolt) {
				bolt = entity.getId();
				struck = time;
				boltX = entity.getX();
				boltZ = entity.getZ();
			}
		}
		float strength = (float) Math.clamp(1 - (time - struck) / 12, 0, 1);
		CloudLightVolume.flash(0, boltX, cloudHeight + 30, boltZ, strength);
	}

	/** How long the last light update held the render thread. */
	public static double lightUpdateMilliseconds() {
		return updateMilliseconds;
	}

	static float weight(SimulatedSource.Keys keys, double time) {
		double from = keys.from().time(), to = keys.to().time();
		return to <= from ? 1 : (float) Math.clamp((time - from) / (to - from), 0, 1);
	}

	private static void frame(int i, int color, CloudQuality quality, Vec3 camera, double time, float weight, float partial) {
		float rise = GROUPS[i].layer.rise();
		double x = (shown.originX[i] + (double) shown.moveX[i] * weight) * SpanMap.CELL - camera.x;
		double z = (shown.originZ[i] + (double) shown.moveZ[i] * weight) * SpanMap.CELL - camera.z;
		if (shown.blocks) {
			// Blocks drift whole with the wind, by its exact offset.
			x = shown.originX[i] * (double) SpanMap.CELL + GROUPS[i].drift(shown.wind, time, true) - camera.x;
			z = shown.originZ[i] * (double) SpanMap.CELL + GROUPS[i].drift(shown.wind, time, false) - camera.z;
		}
		CloudPass pass = PASSES[i];
		pass.blocked = shown.blocks;
		pass.morph = weight;
		pass.perPixel = quality == CloudQuality.EXTREME;
		pass.light = light;
		pass.inside = fogged;
		pass.frame(color, (float) x, (float) (cloudHeight + rise - camera.y), (float) z, quality.range(), cloudHeight + rise, 0, rise,
			shown.radius * (float) SpanMap.CELL, Math.floorMod(shown.originX[i] * SpanMap.CELL, 4096),
			Math.floorMod(shown.originZ[i] * SpanMap.CELL, 4096), CloudLight.now(quality, partial));
	}

	/** One part of one mesh a frame; the old sky stays until all of the new one is there. */
	private static void upload() {
		if (arriving == null) return;
		if (PASSES[uploading].ready()) {
			uploading++;
		} else {
			PASSES[uploading].stepBack();
			return;
		}
		if (uploading < GROUPS.length) return;
		for (CloudPass pass : PASSES) pass.swap();
		shown = arriving;
		arriving = null;
		SpanSky.shade(shown.keys, shown.radius, shown.blocks ? blocks : null);
	}

	private static void request(SimulatedSource.Keys keys, SkyWind wind, CloudQuality quality, float height, double eye) {
		if (job != null && job.isDone()) collect();
		if (job != null || arriving != null) return;
		Sky latest = shown;
		if (latest != null && latest.keys.to() == keys.to() && latest.keys.to().time() == keys.to().time()) return;
		int radius = quality == CloudQuality.EXTREME ? SpanMap.SIDE / 2 : 96;
		SpanBlocks[] kept = blocks;
		int samples = quality.shade();
		job = CloudScheduler.WORKER.submit(() -> {
			try {
				return build(keys, wind, kept, radius, samples);
			} catch (RuntimeException e) {
				// The sky must not be lost: the span drawing takes over.
				Candela.LOGGER.warn("Cloud blocks failed", e);
				return buildSpans(keys, wind, radius, height, eye);
			}
		});
	}

	private static Sky build(SimulatedSource.Keys keys, SkyWind wind, SpanBlocks[] kept, int radius, int samples) {
		long start = System.nanoTime();
		int n = GROUPS.length;
		CloudMesher.Mesh[] meshes = new CloudMesher.Mesh[n];
		int[] originX = new int[n], originZ = new int[n];
		for (int i = 0; i < n; i++) {
			// The first sky has nothing to change from.
			if (kept[i].side() != radius * 2) kept[i].next(keys.from(), wind, radius);
			kept[i].next(keys.to(), wind, radius);
			originX[i] = kept[i].originX();
			originZ[i] = kept[i].originZ();
			meshes[i] = kept[i].mesh(samples);
		}
		return new Sky(keys, meshes, originX, originZ, new int[n], new int[n], radius, true, wind, (System.nanoTime() - start) / 1.0e6);
	}

	private static Sky buildSpans(SimulatedSource.Keys keys, SkyWind wind, int radius, float height, double eye) {
		long start = System.nanoTime();
		int n = GROUPS.length;
		CloudMesher.Mesh[] meshes = new CloudMesher.Mesh[n];
		int[] originX = new int[n], originZ = new int[n], moveX = new int[n], moveZ = new int[n];
		for (int i = 0; i < n; i++) {
			SpanGroup group = GROUPS[i];
			moveX[i] = group.cells(wind, keys.from().time(), keys.to().time(), true, SpanMap.CELL);
			moveZ[i] = group.cells(wind, keys.from().time(), keys.to().time(), false, SpanMap.CELL);
			SpanColumns columns = SpanColumns.of(keys.from(), keys.to(), group, radius, moveX[i], moveZ[i]);
			originX[i] = columns.originX;
			originZ[i] = columns.originZ;
			meshes[i] = SpanMesher.mesh(columns, height + group.layer.rise(), eye);
		}
		return new Sky(keys, meshes, originX, originZ, moveX, moveZ, radius, false, wind, (System.nanoTime() - start) / 1.0e6);
	}

	private static void collect() {
		try {
			arriving = job.get();
			uploading = 0;
			for (int i = 0; i < GROUPS.length; i++) PASSES[i].begin(arriving.meshes[i]);
		} catch (ExecutionException e) {
			Candela.LOGGER.warn("Cloud span mesh failed", e.getCause());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		job = null;
	}

	static void draw(RenderPass pass) {
		Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
		boolean below = above < CloudLayer.MID.rise();
		for (int i = 0; i < GROUPS.length; i++) {
			PASSES[below ? i : GROUPS.length - 1 - i].draw(pass, inside, modelView);
		}
	}

	static void drawDepth(RenderPass pass, GpuBufferSlice projection, Matrix4f modelView) {
		for (CloudPass group : PASSES) group.drawDepth(pass, inside, projection, modelView);
	}

	public static boolean active() {
		return active;
	}

	/** How much the camera is in cloud or fog, 0..1, eased over time. */
	public static float fogged() {
		return active ? fogged : 0;
	}

	static float cloudHeight() {
		return cloudHeight;
	}

	/** A group's blocks while the worker leaves them alone, else null: ask again. For the checks. */
	public static @Nullable SpanBlocks drawnBlocks(SpanGroup group) {
		return active && job == null && arriving == null ? blocks[group.ordinal()] : null;
	}

	public static int quads() {
		int sum = 0;
		for (CloudPass pass : PASSES) sum += active ? pass.quads() : 0;
		return sum;
	}

	public static long bytes() {
		long sum = 0;
		for (CloudPass pass : PASSES) sum += pass.bytes();
		return sum;
	}

	/** How long the last set of meshes took on the worker. */
	public static double meshMilliseconds() {
		return shown == null ? 0 : shown.milliseconds;
	}

	static void release() {
		if (job != null) job.cancel(false);
		job = null;
		arriving = shown = null;
		blocks = fresh();
		born = -1;
		active = false;
		fogged = 0;
		for (CloudPass pass : PASSES) pass.release();
		SpanSky.release();
		CloudLightVolume.release();
		light = null;
	}
}
