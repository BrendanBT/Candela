package dev.candela.particle.base;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import dev.candela.Candela;
import dev.candela.Feature;
import net.minecraft.resources.Identifier;

/**
 * One kind of particle, worked out in its vertex shader from time and place alone. Called on the render thread inside
 * {@link ElementFrame#prepare}, except {@link #layout} and {@link #bind}.
 * <p>Speck i depends on i, time and data only, never on the count, and is valid for all i below {@link #most}. The first
 * k specks look like the whole crowd, only thinner. A changing wind is summed up into a path here and handed over in
 * {@link #data}.
 */
public interface ParticleElement {
	enum Stage {
		BEFORE_WATER,
		AFTER_WATER
	}

	String id();

	/** Blocks a texel, 1/40 to 1/16. Read once. */
	float texel();

	/** Specks wanted at density 100, 0 for none. Changes slowly, at most 5 % of {@link #most} a tick: specks come and go whole. */
	int count(ElementInputs in);

	/** The highest count at a quality from 1 to 4. The base cuts it at three times the default. */
	default int most(int level) {
		return ElementFrame.most(level);
	}

	default Feature feature() {
		return Feature.PARTICLES;
	}

	/** Blocks from the camera at which specks are gone, at most 256. */
	default float reach() {
		return 32.0F;
	}

	/** The one flat alpha of see-through specks, .4 to 1; below 1 only for {@link Elements#VEILED}. Read once. */
	default float veil() {
		return 1.0F;
	}

	default Stage stage(ElementInputs in) {
		return Stage.AFTER_WATER;
	}

	/** Once in each frame in which the game time has changed. Long scans go to a worker. */
	default void tick(ElementInputs in) {
	}

	/** Vec4s in the shader's ElementData block, 1 to 1024. Read once. */
	default int dataSize() {
		return 1;
	}

	/** Writes exactly {@link #dataSize} vec4s. */
	default void data(Std140Builder out, ElementInputs in) {
		for (int i = dataSize(); i > 0; i--) out.putVec4(0, 0, 0, 0);
	}

	default Identifier shader() {
		return Candela.id("core/particle_" + id());
	}

	default Identifier sheet() {
		return Candela.id("textures/particle_sheet/" + id() + ".png");
	}

	/** Blocks and samplers of the element's own shader code. */
	default void layout(BindGroupLayout.Builder layout) {
	}

	/** Binds what {@link #layout} added. Runs inside a render pass, so it never prepares or rotates a buffer. */
	default void bind(RenderPass pass) {
	}
}
