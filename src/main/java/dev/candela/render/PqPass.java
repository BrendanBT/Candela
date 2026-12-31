package dev.candela.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Settings;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.jspecify.annotations.Nullable;

/** The normal screenshot and temporal history stay SDR. Only the image sent to the window is PQ. */
final class PqPass {
	private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("Candela PQ", GpuFormat.RGBA16_FLOAT);
	private static final RenderPipeline PIPELINE = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/hdr10"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/hdr10"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("Calibration", UniformType.UNIFORM_BUFFER)
			.withUniform("FrameSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("BeforeSampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.withUniform("RadianceSampler", UniformType.COMBINED_IMAGE_SAMPLER).build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT).build();
	private static GpuTextureView before, output;
	private static MappableRingBuffer calibration;

	private static GpuTextureView resize(GpuTextureView view, GpuTexture source, boolean encode) {
		var format = encode ? GpuFormat.RGBA16_FLOAT : source.getFormat();
		int w = source.getWidth(0), h = source.getHeight(0);
		if (view != null) {
			var texture = view.texture();
			if (texture.getWidth(0) == w && texture.getHeight(0) == h && texture.getFormat() == format) return view;
			view.close();
			texture.close();
		}
		var device = RenderSystem.getDevice();
		int flags = encode ? GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT : GpuTexture.USAGE_COPY_DST;
		return device.createTextureView(device.createTexture("Candela HDR10", flags | GpuTexture.USAGE_TEXTURE_BINDING, format, w, h, 1, 1));
	}

	static void release() {
		if (before != null) {
			before.close();
			before.texture().close();
			before = null;
		}
		if (output != null) {
			output.close();
			output.texture().close();
			output = null;
		}
		if (calibration != null) {
			calibration.close();
			calibration = null;
		}
	}

	static void snapshot(RenderTarget target) {
		before = resize(before, target.getColorTexture(), false);
		RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(target.getColorTexture(), before.texture(), 0, 0, 0, 0, 0, target.width, target.height);
	}

	static GpuTextureView encode(GpuTextureView frame, @Nullable GpuTextureView scene) {
		output = resize(output, frame.texture(), true);
		var preview = CalibrationPreview.current();
		boolean world = preview == null && scene != null && before != null && before.texture().getWidth(0) == frame.texture().getWidth(0)
			&& before.texture().getHeight(0) == frame.texture().getHeight(0);
		if (calibration == null) calibration = new MappableRingBuffer(() -> "HDR calibration", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 48);
		calibration.rotate();
		try (var map = calibration.currentBuffer().map(false, true)) {
			var data = map.data();
			data.putFloat(preview == null ? Settings.paperWhite : preview.paperWhite()).putFloat(preview == null ? Settings.peakNits : preview.peakNits())
				.putFloat(preview == null ? Settings.uiNits : preview.uiNits()).putFloat(world ? Settings.exposure * 0.01F : 0);
			data.putFloat(((preview == null ? Settings.shadowLevel : preview.shadowLevel()) - 40) * 0.1F)
				.putFloat(preview == null ? 0 : preview.step()).putFloat(0).putFloat(0);
			data.putFloat(preview == null ? 0 : preview.x()).putFloat(preview == null ? 0 : preview.y())
				.putFloat(preview == null ? 0 : preview.side()).putFloat(0);
		}
		try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela HDR10", LAYOUT, output)) {
			var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE, pass.activeSubpass()));
			pass.setUniform("Calibration", calibration.currentBuffer());
			pass.setUniform("FrameSampler", frame, sampler);
			pass.setUniform("BeforeSampler", world ? before : frame, sampler);
			pass.setUniform("RadianceSampler", world ? scene : frame, sampler);
			pass.draw(3, 1, 0, 0);
		}
		return output;
	}
}
