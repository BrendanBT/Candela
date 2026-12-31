package dev.candela.particle.base;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.world.LightVolume;

/** What include/particle_light.glsl needs from a pipeline. Its plain light reads only blocks that are always bound, so nothing yet. */
final class ElementLight {
	private ElementLight() {
	}

	static void layout(BindGroupLayout.Builder layout) {
	}

	/** The volume's views change within a frame, so they are read here. */
	static void bind(RenderPass pass, LightVolume volume, GpuTextureView sunShadow) {
	}
}
