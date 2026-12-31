package dev.candela.particle;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.gpu.GpuCapabilities;
import dev.candela.render.GpuTimer;
import dev.candela.weather.falls.Falls;
import dev.candela.weather.falls.SprayPlan;
import dev.candela.world.LightVolume;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Particles that live in GPU buffers and are moved there by compute. Their sources are the falls near the player at
 * particle quality High and Extreme, and a fountain of grit behind a debug switch ({@code -Dcandela.fountain=true}).
 * Nothing is made or dispatched while there is no source.
 */
public final class Particles {
	/** Debug switch. */
	public static boolean fountain = Boolean.getBoolean("candela.fountain");
	/** Where the fountain stands; null puts it in front of the camera once. */
	public static @Nullable Vec3 source;
	/** Slots in the ring while the fountain is on, a multiple of 1024. */
	public static int capacity = 65536;
	/** For tests: build the compute side as on a card without ray tracing. Takes effect when next switched on. */
	public static boolean forceNoRays;
	public static final GpuTimer SIM_TIME = new GpuTimer();
	public static final GpuTimer DRAW_TIME = new GpuTimer();
	/** Mean life of a grit particle: what the ring is filled in. */
	private static final double GRIT_LIFE = 4.5;
	/** How long after the last source the particles already made are still moved, in ticks. */
	private static final long LINGER = 200;

	/** One particle as read back in tests. */
	public record Sample(int slot, Vec3 position, Vec3 velocity, double age, double life, boolean resting, Emitter.Kind kind) {
	}

	private static @Nullable Simulation simulation;
	private static boolean failed;
	private static long lastSource;

	private Particles() {
	}

	public static boolean active() {
		return !failed && (fountain || simulation != null || Falls.enabled() && !Falls.emitters().isEmpty());
	}

	/** Steps and draws, once a frame outside any render pass, after the Lighting block and the light volume are up to date. */
	public static void frame(RenderTarget target, GpuTextureView lit, RenderPassLayout layout, GpuBuffer lighting, LightVolume volume,
			GpuTextureView shadows, GpuTextureView waterDepth, Vec3 eye, ClientLevel level) {
		List<Emitter> emitters = new ArrayList<>(Falls.enabled() ? Falls.emitters() : List.of());
		int slots = fountain ? capacity : Feature.PARTICLES.level() >= 4 ? 131072 : 40960;
		if (fountain) {
			if (source == null) {
				var forward = Minecraft.getInstance().gameRenderer.mainCamera().forwardVector();
				source = eye.add(forward.x() * 6.0, -1.0, forward.z() * 6.0);
			}
			emitters.add(new Emitter(Emitter.Kind.FOUNTAIN, source.x, source.y, source.z, 0, 0, 0, 15, (float) (slots / GRIT_LIFE), 1, false));
		}
		if (!emitters.isEmpty()) lastSource = level.getGameTime();
		boolean idle = emitters.isEmpty() && Math.abs(level.getGameTime() - lastSource) > LINGER;
		if (failed || idle || !fountain && !Falls.enabled()) {
			release();
			return;
		}
		if (simulation != null && simulation.capacity != slots) release();
		if (simulation == null) {
			// Nothing to do until a source turns up.
			if (emitters.isEmpty()) return;
			try {
				VulkanDevice device = GpuCapabilities.vulkanDevice();
				if (device == null) throw new IllegalStateException("The game is not on Vulkan");
				simulation = new Simulation(device, GpuCapabilities.detect().rayTracing() && !forceNoRays, slots);
			} catch (RuntimeException e) {
				Candela.LOGGER.error("GPU particles are not available", e);
				failed = true;
				return;
			}
		}
		SIM_TIME.begin();
		simulation.step(level, eye, emitters, fountain ? 0 : slots / 4, lighting, volume);
		SIM_TIME.end();
		DRAW_TIME.begin();
		DrawPass.draw(target, lit, layout, lighting, shadows, volume, waterDepth, simulation.drawn(), slots);
		DRAW_TIME.end();
		boolean extreme = Feature.PARTICLES.level() >= 4;
		FauxPuffs.draw(target, lit, layout, lighting, shadows, volume.blocks(), volume.light(), waterDepth,
			MistSources.of(emitters, extreme ? SprayPlan.Level.EXTREME : SprayPlan.Level.HIGH), extreme ? FauxPuffs.Limit.EXTREME : FauxPuffs.Limit.HIGH, eye,
			level);
	}

	private static void release() {
		if (simulation != null) {
			simulation.close();
			simulation = null;
		}
	}

	/** Dispatches recorded since the buffers were made; 0 while off. */
	public static long dispatches() {
		return simulation == null ? 0 : simulation.dispatches;
	}

	/** For tests: copies the state at the next frame. Read it with {@link #snapshot} some frames later. */
	public static void requestSnapshot() {
		if (simulation != null) simulation.snapshotWanted = true;
	}

	/** The live particles of the last copy, positions in world blocks. */
	public static List<Sample> snapshot() {
		return simulation == null ? new ArrayList<>() : simulation.snapshot();
	}
}
