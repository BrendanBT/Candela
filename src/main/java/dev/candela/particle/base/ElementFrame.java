package dev.candela.particle.base;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.particle.Particles;
import dev.candela.render.water.Surf;
import dev.candela.weather.local.LocalWindGpu;
import dev.candela.weather.wind.SwayBinding;
import dev.candela.world.ShadowGeometry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** Works out once a frame how many specks each element draws, and writes their uniform blocks. */
public final class ElementFrame {
	/** By quality: the specks an element has at most by default, and all elements together. */
	private static final int[] MOST = {0, 512, 2048, 4096, 16384}, CAP = {0, 1536, 6144, 12288, 49152};
	private static final int VEC4 = 16;
	/** The shaders' clock starts again once an hour, in ticks. */
	private static final long HOUR = 72000;

	private static long lastTicks = Long.MIN_VALUE;
	private static @Nullable MappableRingBuffer view;
	private static boolean any;

	private ElementFrame() {
	}

	static int most(int level) {
		return MOST[level];
	}

	/** Whether an element draws this frame. */
	public static boolean any() {
		return any;
	}

	static GpuBuffer view() {
		return view.currentBuffer();
	}

	/** Once a frame, before the shadow map and outside any render pass. */
	public static void prepare(ClientLevel level, Vec3 eye, Vector3f light, int height, Matrix4f projection, boolean submerged, ShadowGeometry geometry) {
		long start = System.nanoTime();
		Elements.frames++;
		ElementCost.newFrame();
		long ticks = Elements.testTicks >= 0 ? Elements.testTicks : level.getGameTime();
		boolean fresh = ticks != lastTicks;
		lastTicks = ticks;
		float seconds = (float) ((Math.floorMod(ticks, HOUR) + (double) Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false)) * 0.05);
		long sum = 0;
		int highest = 0;
		for (Elements.Slot slot : Elements.SLOTS) {
			long from = System.nanoTime();
			slot.cost.quads = 0;
			try {
				if (slot.active()) {
					int quality = slot.element.feature().level();
					slot.inputs = new ElementInputs(level, eye, ticks, seconds, quality, submerged, light);
					slot.cost.quads = wanted(slot, fresh);
					if (slot.cost.quads > 0) highest = Math.max(highest, quality);
				}
			} catch (RuntimeException e) {
				slot.fail(e);
			}
			sum += slot.cost.quads;
			slot.cost.nanos = System.nanoTime() - from;
		}
		any = false;
		for (Elements.Slot slot : Elements.SLOTS) {
			long from = System.nanoTime();
			if (sum > CAP[highest]) slot.cost.quads = (int) ((long) slot.cost.quads * CAP[highest] / sum);
			if (slot.cost.quads > 0) {
				try {
					write(slot);
				} catch (RuntimeException e) {
					slot.fail(e);
				}
			}
			any |= slot.cost.quads > 0;
			slot.cost.prepared(slot.cost.nanos + System.nanoTime() - from);
		}
		if (any) shared(level, eye, seconds, height, projection);
		ElementCost.spend(System.nanoTime() - start);
	}

	/** What the element asks for, within its own limit. */
	private static int wanted(Elements.Slot slot, boolean fresh) {
		slot.ready();
		ParticleElement element = slot.element;
		ElementInputs in = slot.inputs;
		if (fresh) element.tick(in);
		slot.reach = element.reach();
		Elements.require(slot.reach > 0 && slot.reach <= 256, "reach " + slot.reach);
		slot.stage = element.stage(in);
		Elements.require(slot.stage != null, "no stage");
		int most = element.most(in.quality());
		Elements.require(most >= 0, "most " + most);
		int count = element.count(in);
		Elements.require(count >= 0, "count " + count);
		return (int) Math.min((long) count * Settings.particleDensity / 100, Math.min(most, 3 * MOST[in.quality()]));
	}

	private static MappableRingBuffer ring(String name, int vectors) {
		return new MappableRingBuffer(() -> "Candela particle " + name, GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, vectors * VEC4);
	}

	private static void write(Elements.Slot slot) {
		if (slot.head == null) slot.head = ring(slot.id + " head", 2);
		if (slot.data == null) slot.data = ring(slot.id + " data", slot.dataSize);
		slot.head.rotate();
		try (GpuBufferSlice.MappedView mapped = slot.head.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(mapped.data()).putVec4(slot.texel, slot.veil, slot.reach, slot.inputs.quality())
				.putIVec4(slot.cost.quads, 0, 0, 0);
		}
		slot.data.rotate();
		try (GpuBufferSlice.MappedView mapped = slot.data.currentBuffer().map(false, true)) {
			var bytes = mapped.data();
			int from = bytes.position();
			slot.element.data(Std140Builder.intoBuffer(bytes), slot.inputs);
			Elements.require(bytes.position() - from == slot.dataSize * VEC4, "data is not " + slot.dataSize + " vec4s");
		}
	}

	/** The block all elements read, and the wind and the sea where nothing else refreshes them in this frame. */
	private static void shared(ClientLevel level, Vec3 eye, float seconds, int height, Matrix4f projection) {
		if (view == null) view = ring("view", 3);
		BlockPos at = BlockPos.containing(eye);
		view.rotate();
		try (GpuBufferSlice.MappedView mapped = view.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(mapped.data())
				.putVec4(seconds, 0.5F * Math.abs(projection.m11()), Minecraft.getInstance().getWindow().getHeight(), height)
				.putVec4((float) Mth.positiveModulo(eye.x, 4096.0), (float) eye.y, (float) Mth.positiveModulo(eye.z, 4096.0), 0)
				.putVec4(level.getBrightness(LightLayer.BLOCK, at) / 15.0F, level.getBrightness(LightLayer.SKY, at) / 15.0F, 0, 0);
		}
		if (!SwayBinding.ready() && !Feature.WATER.on() && !Particles.active()) LocalWindGpu.prepare();
		// Binding must find a buffer: inside a pass it is too late to make one.
		else LocalWindGpu.buffer();
		if (!Feature.WATER.on()) Surf.prepare();
	}
}
