package dev.candela.weather.wind;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.weather.local.LocalWindGpu;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * The inputs the sway code needs, and the check that they really get declared and bound. A declared input without a
 * value stops the game, so nothing is declared unless binding is certain, and nothing is patched unless both are.
 */
public final class SwayBinding {
	public static final BindGroupLayout LAYOUT = LocalWindGpu.add(BindGroupLayout.builder()
		.withUniform("Sway", UniformType.UNIFORM_BUFFER)
		.withUniform("SwayAtlas", UniformType.COMBINED_IMAGE_SAMPLER))
		.build();

	private static @Nullable Boolean bindable;
	private static @Nullable Boolean ready;

	private SwayBinding() {
	}

	public static boolean isTerrain(@Nullable Identifier vertex) {
		if (vertex == null) return false;
		String name = vertex.toString();
		return name.equals("minecraft:core/terrain");
	}

	/** Every terrain draw goes through {@code renderLayers}, so its mixin must be there. */
	public static synchronized boolean bindable() {
		if (bindable == null) {
			try {
				ChunkSectionsToRender.class.getDeclaredMethod("renderLayers", ChunkSectionLayer[].class, GpuSampler.class, RenderPass.class,
					GpuTextureView.class, GpuTextureView.class, ChunkSectionsToRender.ImprovedFogTextures.class, boolean.class, OitStage.class, boolean.class);
				bindable = SwayBound.class.isAssignableFrom(ChunkSectionsToRender.class);
			} catch (ReflectiveOperationException | LinkageError e) {
				bindable = false;
			}
		}
		return bindable;
	}

	/** Bindable, and a terrain pipeline built now really gets the layout. */
	public static synchronized boolean ready() {
		if (ready == null) {
			ready = bindable() && RenderPipeline.builder()
				.withLocation(Candela.id("pipeline/sway_probe"))
				.withVertexShader(Identifier.withDefaultNamespace("core/terrain"))
				.withFragmentShader(Identifier.withDefaultNamespace("core/terrain"))
				.withPrimitiveTopology(PrimitiveTopology.QUADS)
				.build().getBindGroupLayouts().contains(LAYOUT);
			if (!ready) Candela.LOGGER.warn("Sway is off: its inputs cannot be declared and bound in this game");
		}
		return ready;
	}
}
