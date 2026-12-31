package dev.candela.weather.cloud;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import dev.candela.Candela;
import dev.candela.render.GpuTimer;
import dev.candela.weather.light.CloudLightVolume;
import net.minecraft.client.renderer.BindGroupLayouts;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/** The GPU side of one layer: its vertex and uniform buffers, and the draw. Render thread only. */
final class CloudPass {
	static final GpuTimer TIME = new GpuTimer();
	private static final RenderPipeline CULLED = pipeline("clouds", true);
	private static final RenderPipeline BOTH_SIDES = pipeline("clouds_both_sides", false);

	private static final RenderPipeline DEPTH_CULLED = depthPipeline("clouds_depth", true);
	private static final RenderPipeline DEPTH_BOTH_SIDES = depthPipeline("clouds_depth_both_sides", false);

	/** Most quads in one upload and one buffer: 4 MB. One part is uploaded a frame. */
	private static final int PART_QUADS = 1 << 16;
	private static final int UNIFORM_BYTES = 64 + CloudLight.BYTES + 16;

	/** One mesh on the GPU. */
	private static final class Set {
		final List<GpuBuffer> parts = new ArrayList<>();
		int quads;

		void close() {
			parts.forEach(GpuBuffer::close);
			parts.clear();
			quads = 0;
		}
	}

	/** Lit at each vertex (High), lit at each pixel (Extreme), and the depth draws; each pair culled and both sides. */
	private static final RenderPipeline[] SPANS = {
		lit("clouds_spans", true, false), lit("clouds_spans_both_sides", false, false),
		lit("clouds_spans_pixel", true, true), lit("clouds_spans_pixel_both_sides", false, true),
		spansDepth("clouds_spans_depth", true), spansDepth("clouds_spans_depth_both_sides", false)};

	/** Meshes of {@link SpanBlocks}: the plain clouds' shader reading packed cells and moments. */
	private static final RenderPipeline[] BLOCKS = {
		blocks("clouds_blocks", true, false), blocks("clouds_blocks_both_sides", false, false),
		blocks("clouds_blocks_depth", true, true), blocks("clouds_blocks_depth_both_sides", false, true)};

	/** For spans: the mesh being drawn is of blocks. */
	boolean blocked;

	/** Meshes of {@link SpanMesher}, and the shader's reading of them. */
	private final boolean spanned;
	/** For spans: how far from the earlier keyframe to the later, and how much the eye is in cloud. */
	float morph, inside;
	/** For spans: lit at each pixel, and this frame's cloud light block. */
	boolean perPixel;
	@Nullable GpuBufferSlice light;
	/** A whole mesh waits in the back buffers. */
	private boolean ready;

	private Set front = new Set(), back = new Set();
	private CloudMesher.@Nullable Mesh pending;
	private int uploaded;
	private @Nullable MappableRingBuffer ubo;

	CloudPass() {
		this(false);
	}

	CloudPass(boolean spanned) {
		this.spanned = spanned;
	}

	private static RenderPipeline lit(String name, boolean cull, boolean pixel) {
		RenderPipeline.Builder builder = builder(name, "core/clouds_spans", cull)
			.withVertexShader(Candela.id("core/clouds_spans"))
			.withBindGroupLayout(CloudLightVolume.layout())
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT));
		return (pixel ? builder.withShaderDefine("CLOUD_PIXEL") : builder).build();
	}

	private static RenderPipeline blocks(String name, boolean cull, boolean depth) {
		RenderPipeline.Builder builder = builder(name, depth ? "core/clouds_depth" : "core/clouds", cull).withShaderDefine("CLOUD_BLOCKS");
		return depth ? builder.withShaderDefine("CLOUD_DEPTH").build() : builder.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).build();
	}

	private static RenderPipeline spansDepth(String name, boolean cull) {
		return builder(name, "core/clouds_depth", cull).withVertexShader(Candela.id("core/clouds_spans"))
			.withShaderDefine("CLOUD_DEPTH").build();
	}

	private static RenderPipeline pipeline(String name, boolean cull) {
		return builder(name, "core/clouds", cull).withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).build();
	}

	private static RenderPipeline depthPipeline(String name, boolean cull) {
		return builder(name, "core/clouds_depth", cull).build();
	}

	private static RenderPipeline.Builder builder(String name, String fragment, boolean cull) {
		return RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/" + name))
			.withVertexShader(Candela.id("core/clouds"))
			.withFragmentShader(Candela.id(fragment))
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayout.builder().withUniform("CloudLayer", UniformType.UNIFORM_BUFFER).build())
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(cull);
	}

	boolean allocated() {
		return !front.parts.isEmpty() || !back.parts.isEmpty() || ubo != null;
	}

	int quads() {
		return front.quads;
	}

	long bytes() {
		long sum = 0;
		for (Set set : List.of(front, back)) {
			for (GpuBuffer part : set.parts) sum += part.size();
		}
		return sum;
	}

	boolean busy() {
		return pending != null;
	}

	/** Starts moving a mesh to the GPU. The one being drawn stays until all of it is there. */
	void begin(CloudMesher.Mesh mesh) {
		if (pending != null) pending.recycle();
		pending = mesh;
		uploaded = 0;
		ready = false;
	}

	/** Uploads the next part, outside any render pass. True on the frame the new mesh takes over. */
	boolean step() {
		stepBack();
		if (!ready) return false;
		swap();
		return true;
	}

	boolean ready() {
		return ready;
	}

	/** Uploads the next part into the back buffers; the drawn mesh is left alone. */
	void stepBack() {
		if (pending == null) return;
		int quads = pending.quads();
		if (uploaded < quads) {
			int part = uploaded / PART_QUADS, count = Math.min(PART_QUADS, quads - uploaded);
			int size = count * 4 * CloudMesher.VERTEX_BYTES;
			var device = RenderSystem.getDevice();
			if (back.parts.size() <= part || back.parts.get(part).size() < size) {
				// Room to grow, so a slowly changing sky rarely needs new buffers.
				int room = Math.min(PART_QUADS * 4 * CloudMesher.VERTEX_BYTES, size + size / 4);
				GpuBuffer made = device.createBuffer(() -> "Candela clouds", GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST, room);
				if (back.parts.size() <= part) back.parts.add(made);
				else back.parts.set(part, made).close();
			}
			device.createCommandEncoder().writeToBuffer(back.parts.get(part).slice(0, size),
				pending.vertices().slice(uploaded * 4 * CloudMesher.VERTEX_BYTES, size));
			uploaded += count;
			if (uploaded < quads) return;
		}
		while (back.parts.size() > (quads + PART_QUADS - 1) / PART_QUADS) back.parts.removeLast().close();
		back.quads = quads;
		pending.recycle();
		pending = null;
		ready = true;
	}

	/** Shows the mesh waiting in the back buffers. */
	void swap() {
		ready = false;
		Set old = front;
		front = back;
		back = old;
	}

	/** Once a frame, outside any render pass. The colour is the game's ARGB; the offset moves the mesh to the camera. */
	void frame(int color, float x, float y, float z, float range, float leanX, float leanZ, float rise, float reach, float placeX, float placeZ,
			CloudLight light) {
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela cloud layer", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, UNIFORM_BYTES);
		}
		ubo.rotate();
		try (var map = ubo.currentBuffer().map(false, true)) {
			map.data().putFloat((color >> 16 & 255) / 255.0F).putFloat((color >> 8 & 255) / 255.0F)
				.putFloat((color & 255) / 255.0F).putFloat((color >>> 24) / 255.0F)
				.putFloat(x).putFloat(y).putFloat(z).putFloat(range)
				.putFloat(leanX).putFloat(leanZ).putFloat(inside).putFloat(morph)
				.putFloat(rise).putFloat(reach).putFloat(placeX).putFloat(placeZ);
			light.write(map.data());
			float[] curve = dev.candela.distant.FarTerrain.horizon();
			// Without the last steep fall of the land (w = 0): a cloud goes under the line only where the globe takes it.
			map.data().putFloat(curve[0]).putFloat(curve[1]).putFloat(curve[2]).putFloat(0.0F);
		}
		// Grows the shared index buffer now, while creating buffers is allowed.
		if (front.quads > 0) RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(Math.min(front.quads, PART_QUADS) * 6);
	}

	/** The default uniforms are already bound and the timer running. */
	void draw(RenderPass pass, boolean bothSides, Matrix4f modelView) {
		if (front.quads == 0 || ubo == null) return;
		if (blocked) {
			submit(pass, BLOCKS[bothSides ? 1 : 0], modelView, false);
			return;
		}
		submit(pass, spanned ? SPANS[(perPixel ? 2 : 0) + (bothSides ? 1 : 0)] : bothSides ? BOTH_SIDES : CULLED, modelView, spanned);
	}

	/** The same triangles with the matrices of the colour draw, so the depths are equal. */
	void drawDepth(RenderPass pass, boolean bothSides, GpuBufferSlice projection, Matrix4f modelView) {
		if (front.quads == 0 || ubo == null) return;
		RenderSystem.bindDefaultUniforms(pass);
		pass.setUniform("Projection", projection);
		submit(pass, blocked ? BLOCKS[bothSides ? 3 : 2] : spanned ? SPANS[bothSides ? 5 : 4] : bothSides ? DEPTH_BOTH_SIDES : DEPTH_CULLED, modelView, false);
	}

	private void submit(RenderPass pass, RenderPipeline pipeline, Matrix4f modelView, boolean lit) {
		var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
		GpuBuffer indexBuffer = indices.getBuffer(Math.min(front.quads, PART_QUADS) * 6);
		pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
		pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(modelView));
		pass.setUniform("CloudLayer", ubo.currentBuffer());
		if (lit) CloudLightVolume.bind(pass, light);
		pass.setIndexBuffer(indexBuffer, indices.type());
		for (int part = 0, left = front.quads; left > 0; part++, left -= PART_QUADS) {
			pass.setVertexBuffer(0, front.parts.get(part).slice());
			pass.drawIndexed(Math.min(left, PART_QUADS) * 6, 1, 0, 0, 0);
		}
	}

	void release() {
		front.close();
		back.close();
		if (pending != null) pending.recycle();
		pending = null;
		if (ubo != null) ubo.close();
		ubo = null;
	}
}
