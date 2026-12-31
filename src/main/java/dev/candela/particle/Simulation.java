package dev.candela.particle;

import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.candela.rt.Vk;
import dev.candela.weather.local.LocalWindGpu;
import dev.candela.weather.wind.SwayBinding;
import dev.candela.world.LightVolume;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkCommandBuffer;

/** The buffers and the two compute steps: new particles into the ring, then everything moved. */
final class Simulation {
	private static final int STATE_BYTES = 48;
	private static final int UBO_SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().get();
	private static final int UBO = VK12.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
	private static final int DATA = VK12.VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
	private static final int IMAGE = VK12.VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
	/** Room for the sources of one frame, 48 bytes each. */
	private static final int EMITTERS = 192;
	/** After a clear the ring is run this far ahead, so it comes back full, with mixed ages. */
	private static final int WARM_STEPS = 12;
	private static final float WARM_DT = 0.25F;
	private static final double FADE = 0.5;

	/** Kept for the game's run: an allocator and its pools, made once for each kind of card. */
	private static Vk withRays, withoutRays;

	final int capacity;
	private final Vk vk;
	private final Vk.Pipeline emit;
	private final Vk.Pipeline simulate;
	private final Vk.Buffer state;
	private final Vk.Buffer[] uniforms = new Vk.Buffer[Vk.FRAMES];
	private final Vk.Buffer[] sources = new Vk.Buffer[Vk.FRAMES];
	private final int rows;
	private Vk.Image image;
	private final GpuTexture texture;
	private final GpuTextureView view;
	private Vk.Buffer readback;
	private final Timeline time = new Timeline();
	/** Drops and everything else use the front of the ring, mist the back, so fast drops never overwrite slow mist. */
	private final Segment front = new Segment(), back = new Segment();
	private int seed = 1;
	/** Set until the blocks around the source are known and the ring has been run ahead. */
	private boolean warming;
	private double clearedAt;
	boolean snapshotWanted;
	private Vec3 snapshotOrigin = Vec3.ZERO;
	long dispatches;

	Simulation(VulkanDevice device, boolean rays, int capacity) {
		if (rays ? withRays == null : withoutRays == null) {
			Vk made = new Vk(device, rays);
			if (rays) withRays = made;
			else withoutRays = made;
		}
		this.vk = rays ? withRays : withoutRays;
		this.capacity = capacity;
		this.emit = this.vk.pipeline("particle/emit", new int[] {UBO, DATA, DATA}, List.of(), List.of(), 24);
		this.simulate = this.vk.pipeline("particle/simulate", new int[] {UBO, UBO, UBO, DATA, IMAGE}, List.of("LocalWindMap", "BlockSampler", "LightSampler"), List.of(), 24);
		this.state = this.vk.buffer((long) capacity * STATE_BYTES,
			VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK12.VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK12.VK_BUFFER_USAGE_TRANSFER_DST_BIT, false);
		for (int i = 0; i < Vk.FRAMES; i++) {
			this.uniforms[i] = this.vk.buffer(UBO_SIZE, VK12.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, true);
			this.sources[i] = this.vk.buffer(EMITTERS * 48L, VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, true);
		}
		// Two texels a particle, 512 particles a row.
		this.rows = capacity / 512;
		this.texture = RenderSystem.getDevice().createTexture("Candela particle state", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
			GpuFormat.RGBA32_FLOAT, 1024, this.rows, 1, 1);
		this.view = RenderSystem.getDevice().createTextureView(this.texture);
	}

	GpuTextureView drawn() {
		return this.view;
	}

	void step(ClientLevel level, Vec3 eye, List<Emitter> emitters, int mistSlots, GpuBuffer lighting, LightVolume volume) {
		if (!SwayBinding.ready()) LocalWindGpu.prepare();
		double seconds = (level.getGameTime() + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false)) * 0.05;
		this.time.advance(level, eye, seconds);
		int frame = this.vk.nextFrame();
		VkCommandBuffer commands = this.vk.encoder().allocateAndBeginTransientCommandBuffer();
		Vk.barrier(commands);
		if (this.image == null) this.image = this.vk.image(commands, 1024, this.rows, VK12.VK_FORMAT_R32G32B32A32_SFLOAT);
		if (this.time.clear) {
			VK12.vkCmdFillBuffer(commands, this.state.handle(), 0L, VK12.VK_WHOLE_SIZE, 0);
			Vk.barrier(commands);
			this.front.restart();
			this.back.restart();
			this.warming = true;
			this.clearedAt = seconds;
		}
		// Without the blocks under the source, a run ahead would drop everything through the floor. Two seconds at most.
		boolean warm = this.warming && (seconds - this.clearedAt > 2.0 || !emitters.isEmpty() && known(volume, BlockPos.containing(emitters.getFirst().x(), emitters.getFirst().y(), emitters.getFirst().z())));
		double fade = this.warming ? 1.0 : Math.clamp((seconds - this.clearedAt) / FADE, 0.0, 1.0);
		if (warm) {
			this.warming = false;
			this.clearedAt = seconds;
			fade = 0.0;
		}

		ByteBuffer mapped = this.uniforms[frame].mapped().duplicate().order(ByteOrder.nativeOrder());
		Std140Builder.intoBuffer(mapped)
			.putVec4((float) (seconds % 3600.0), 0.0F, 0.0F, 0.0F)
			.putVec4((float) (eye.x - this.time.originX), (float) (eye.y - this.time.originY), (float) (eye.z - this.time.originZ), (float) fade)
			.putVec4(this.time.shiftX, this.time.shiftY, this.time.shiftZ, 0.0F);

		this.front.place(0, this.capacity - mistSlots);
		this.back.place(this.capacity - mistSlots, mistSlots);
		this.front.count = this.back.count = 0;
		this.front.rate = this.back.rate = 0.0;
		ByteBuffer list = this.sources[frame].mapped().duplicate().order(ByteOrder.nativeOrder());
		for (Segment segment : new Segment[] {this.front, this.back}) this.write(list, segment, emitters, mistSlots > 0);

		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		long uniform = this.uniforms[frame].handle();
		try (Vk.Bindings emitting = this.vk.new Bindings(this.emit, 3); Vk.Bindings moving = this.vk.new Bindings(this.simulate, 8)) {
			emitting.uniform(uniform).storage(this.state).storage(this.sources[frame]);
			moving.uniform(lighting).uniform(LocalWindGpu.buffer()).uniform(uniform).storage(this.state).image(this.image)
				.texture(LocalWindGpu.view(), nearest).texture(volume.blocks(), nearest).texture(volume.light(), nearest);
			Pass pass = new Pass(commands, emitting, moving);
			if (warm) {
				for (int i = 0; i < WARM_STEPS; i++) pass.run(WARM_DT, 0);
			}
			for (int i = 0; i < this.time.steps; i++) {
				float dt = (float) (this.time.dt / this.time.steps);
				pass.run(this.warming ? 0.0F : dt, (i == 0 ? 1 : 0) | (i == this.time.steps - 1 ? 2 : 0));
			}
		}
		this.vk.copy(commands, this.image, this.texture);
		if (this.snapshotWanted) {
			this.snapshotWanted = false;
			if (this.readback == null) this.readback = this.vk.buffer((long) this.capacity * STATE_BYTES, VK12.VK_BUFFER_USAGE_TRANSFER_DST_BIT, true);
			this.vk.copy(commands, this.state, this.readback);
			this.snapshotOrigin = new Vec3(this.time.originX, this.time.originY, this.time.originZ);
		}
		Vk.barrier(commands);
		Vk.check(VK12.vkEndCommandBuffer(commands), "commands");
		this.vk.encoder().execute(commands);
	}

	/** The segment's sources, each with its share of the segment's particles summed up to and including it. */
	private void write(ByteBuffer list, Segment segment, List<Emitter> emitters, boolean split) {
		boolean mist = segment == this.back;
		for (Emitter e : emitters) {
			if ((split && e.kind() == Emitter.Kind.MIST) == mist) segment.rate += e.rate();
		}
		segment.first = list.position() / 48;
		double sum = 0.0;
		for (Emitter e : emitters) {
			if ((split && e.kind() == Emitter.Kind.MIST) != mist || list.remaining() < 48) continue;
			sum += e.rate();
			list.putFloat((float) (e.x() - this.time.originX)).putFloat((float) (e.y() - this.time.originY))
				.putFloat((float) (e.z() - this.time.originZ)).putFloat((float) (sum / segment.rate));
			list.putFloat(e.halfX()).putFloat(e.height()).putFloat(e.halfZ()).putFloat((float) e.y());
			list.putInt(e.kind().ordinal()).putInt(e.open()).putFloat(e.linger()).putInt(e.frost() ? 1 : 0);
			segment.count++;
		}
	}

	private static final class Segment {
		int base, size, head, first, count;
		double emitted, rate;

		void place(int base, int size) {
			this.base = base;
			this.size = size;
		}

		void restart() {
			this.head = 0;
			this.emitted = 0.0;
		}
	}

	private static boolean known(LightVolume volume, BlockPos source) {
		return volume.holds(source) && volume.holds(source.below(2));
	}

	/** One emit and one move. The first of each writes its descriptor set, later ones use it again. */
	private final class Pass {
		private final VkCommandBuffer commands;
		private final Vk.Bindings emitting, moving;
		private boolean emitSet, moveSet;

		Pass(VkCommandBuffer commands, Vk.Bindings emitting, Vk.Bindings moving) {
			this.commands = commands;
			this.emitting = emitting;
			this.moving = moving;
		}

		private void emit(Segment segment, float dt, int seconds) {
			Simulation s = Simulation.this;
			if (segment.count == 0) return;
			segment.emitted += segment.rate * dt;
			// At most a thirtieth of the segment at once.
			int count = (int) Math.min(segment.emitted, segment.size / 30);
			segment.emitted = Math.min(segment.emitted - count, 1.0);
			if (count == 0) return;
			int[] push = {segment.head, count, segment.size, s.seed += 104729, seconds, segment.first | segment.count << 8 | segment.base / 1024 << 16};
			// Rows of 1024, eight rows to a group.
			int height = (count + 1023) / 1024;
			if (this.emitSet) this.emitting.again(this.commands, 1024, height, push);
			else this.emitting.dispatch(this.commands, 1024, height, push);
			this.emitSet = true;
			segment.head = (segment.head + count) % segment.size;
			s.dispatches++;
		}

		void run(float dt, int flags) {
			Simulation s = Simulation.this;
			int seconds = Float.floatToRawIntBits(dt);
			this.emit(s.front, dt, seconds);
			this.emit(s.back, dt, seconds);
			int[] push = {0, 0, s.capacity, 0, seconds, flags};
			if (this.moveSet) this.moving.again(this.commands, 1024, s.capacity / 1024, push);
			else this.moving.dispatch(this.commands, 1024, s.capacity / 1024, push);
			this.moveSet = true;
			s.dispatches++;
		}
	}

	List<Particles.Sample> snapshot() {
		List<Particles.Sample> out = new ArrayList<>();
		if (this.readback == null) return out;
		ByteBuffer data = this.readback.mapped().duplicate().order(ByteOrder.nativeOrder());
		for (int i = 0; i < this.capacity; i++) {
			int at = i * STATE_BYTES;
			float age = data.getFloat(at + 12), life = data.getFloat(at + 28);
			if (age >= life) continue;
			out.add(new Particles.Sample(i, this.snapshotOrigin.add(data.getFloat(at), data.getFloat(at + 4), data.getFloat(at + 8)),
				new Vec3(data.getFloat(at + 16), data.getFloat(at + 20), data.getFloat(at + 24)), age, life, (data.getInt(at + 44) & 1) != 0, Emitter.Kind.values()[data.getInt(at + 44) >>> 8 & 3]));
		}
		return out;
	}

	void close() {
		this.vk.free(this.emit);
		this.vk.free(this.simulate);
		this.vk.free(this.state);
		this.vk.free(this.readback);
		for (Vk.Buffer uniform : this.uniforms) this.vk.free(uniform);
		for (Vk.Buffer list : this.sources) this.vk.free(list);
		this.vk.free(this.image);
		this.view.close();
		this.texture.close();
	}
}
