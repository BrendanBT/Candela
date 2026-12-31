package dev.candela.weather.local;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * The local wind for shaders: include/local_wind.glsl. A pipeline that includes it adds {@link #add} to its layout and
 * calls {@link #bind} in its pass. The texture wraps by world cell, so moving the field never moves a value.
 */
public final class LocalWindGpu {
	private static final int SIDE = WindField.SIDE;
	/** Two pages above each other: wind and tops, then gust and open water. */
	private static final int BYTES = SIDE * SIDE * 2 * 8;
	private static final int SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().get();

	private static @Nullable MappableRingBuffer ubo;
	private static @Nullable GpuTexture texture;
	private static @Nullable GpuTextureView view;
	private static int uploaded = -1;

	private LocalWindGpu() {
	}

	public static BindGroupLayout.Builder add(BindGroupLayout.Builder layout) {
		return layout.withUniform("LocalWind", UniformType.UNIFORM_BUFFER)
			.withUniform("LocalWindMap", UniformType.COMBINED_IMAGE_SAMPLER);
	}

	/** Once a frame, outside any render pass. */
	public static void prepare() {
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela local wind", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
			texture = RenderSystem.getDevice().createTexture("Candela local wind map",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA16_FLOAT, SIDE, SIDE * 2, 1, 1);
			view = RenderSystem.getDevice().createTextureView(texture);
		}
		WindField field = LocalWind.field();
		if (uploaded != LocalWind.version()) {
			uploaded = LocalWind.version();
			upload(field);
		}
		WindQuery.Frame frame = WindFrame.current();
		ubo.rotate();
		try (var map = ubo.currentBuffer().map(false, true)) {
			Std140Builder out = Std140Builder.intoBuffer(map.data());
			if (field == null || frame == null) {
				out.putVec4(0, 0, 0, 0).putVec4(0, 0, 0, 0).putVec4(0, 0, 0, 0);
			} else {
				out.putVec4((float) frame.windX(), (float) frame.windZ(), (float) frame.gust(), 1)
					.putVec4((float) WindFrame.wrap(frame.cameraX()), (float) WindFrame.wrap(frame.cameraZ()), 0, 0)
					.putVec4((float) frame.driftX(), (float) frame.driftZ(), 0, 0);
			}
		}
	}

	private static void upload(@Nullable WindField field) {
		ByteBuffer data = MemoryUtil.memCalloc(BYTES);
		try {
			if (field != null) fill(data, field);
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, data, 0, 0, 0, 0, SIDE, SIDE * 2);
		} finally {
			MemoryUtil.memFree(data);
		}
	}

	private static void fill(ByteBuffer data, WindField field) {
		for (int z = field.originZ; z < field.originZ + SIDE; z++) {
			for (int x = field.originX; x < field.originX + SIDE; x++) {
				int source = field.index(x, z);
				int target = ((x & SIDE - 1) + (z & SIDE - 1) * SIDE) * 8;
				int second = target + SIDE * SIDE * 8;
				for (int c = 0; c < 4; c++) data.putShort(target + c * 2, Float.floatToFloat16(field.values[source + c]));
				data.putShort(second, Float.floatToFloat16(field.values[source + WindField.GUST]));
				data.putShort(second + 2, Float.floatToFloat16(field.values[source + WindField.FETCH]));
			}
		}
	}

	/** For compute passes, after {@link #prepare}. */
	public static GpuBuffer buffer() {
		if (ubo == null) prepare();
		return ubo.currentBuffer();
	}

	public static GpuTextureView view() {
		if (ubo == null) prepare();
		return view;
	}

	public static void bind(RenderPass pass) {
		if (ubo == null) prepare();
		pass.setUniform("LocalWind", ubo.currentBuffer());
		pass.setUniform("LocalWindMap", view, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
	}
}
