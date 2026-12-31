package dev.candela.particle.base;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import dev.candela.Candela;
import dev.candela.Settings;
import dev.candela.particle.fallmist.FallmistElement;
import dev.candela.particle.sand.SandElement;
import dev.candela.particle.snow.SnowElement;
import dev.candela.particle.spray.SprayElement;
import dev.candela.particle.wavemist.WavemistElement;
import dev.candela.particle.wind.WindElement;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.jspecify.annotations.Nullable;

/** The six elements. One that breaks its contract or fails is logged once and left out; the others go on. */
public final class Elements {
	/** In drawing order. */
	public static final List<ParticleElement> ALL = List.of(new SandElement(), new WavemistElement(), new FallmistElement(), new SprayElement(),
		new WindElement(), new SnowElement());
	/** The only ones that may have see-through specks. */
	public static final List<String> VEILED = List.of("fallmist", "wavemist");
	private static final float LEAST_TEXEL = 0.025F, MOST_TEXEL = 0.0625F, LEAST_VEIL = 0.4F;
	private static final int MOST_DATA = 1024;

	/** For tests: used instead of the game time, -1 is off. */
	public static long testTicks = -1;
	/** For tests: the next frame sets all six pipelines without drawing. */
	public static boolean testCompile;
	static long frames, draws;

	/** An element with what the base keeps for it. */
	static final class Slot {
		final String id;
		final ElementCost.Entry cost;
		private final ParticleElement real;
		ParticleElement element;
		boolean failed;
		float texel, veil, reach;
		int dataSize;
		ParticleElement.@Nullable Stage stage;
		@Nullable ElementInputs inputs;
		private @Nullable RenderPipeline opaque, veiled;
		@Nullable MappableRingBuffer head, data;

		private Slot(ParticleElement real) {
			this.id = real.id();
			this.cost = ElementCost.of(id);
			this.real = real;
			this.element = real;
		}

		boolean active() {
			return !failed && Settings.simulated() && Settings.particleDensity > 0 && Settings.elements[Settings.ELEMENTS.indexOf(id)]
				&& element.feature().level() > 0;
		}

		RenderPipeline pipeline(boolean veil) {
			return veil ? veiled : opaque;
		}

		/** Reads and checks once what never changes. */
		void ready() {
			if (opaque != null) return;
			texel = element.texel();
			require(texel >= LEAST_TEXEL && texel <= MOST_TEXEL, "texel " + texel);
			veil = element.veil();
			require(veil >= LEAST_VEIL && veil <= 1 && (veil == 1 || VEILED.contains(id)), "veil " + veil);
			dataSize = element.dataSize();
			require(dataSize >= 1 && dataSize <= MOST_DATA, "dataSize " + dataSize);
			require(Minecraft.getInstance().getResourceManager().getResource(element.sheet()).isPresent(), "no sheet " + element.sheet());
			veiled = veil < 1 ? ElementDraw.pipeline(id, element, true) : null;
			opaque = ElementDraw.pipeline(id, element, false);
		}

		void fail(RuntimeException error) {
			failed = true;
			cost.quads = 0;
			Candela.LOGGER.error("Particle element {} is off: {}", id, error.getMessage() == null ? error : error.getMessage(), error);
		}

		private void put(@Nullable ParticleElement other) {
			if (head != null) head.close();
			if (data != null) data.close();
			head = null;
			data = null;
			opaque = null;
			veiled = null;
			failed = false;
			cost.quads = 0;
			element = other == null ? real : other;
		}
	}

	static final List<Slot> SLOTS = ALL.stream().map(Slot::new).toList();

	private Elements() {
	}

	static void require(boolean held, String what) {
		if (!held) throw new IllegalArgumentException(what);
	}

	private static Slot slot(String id) {
		for (Slot slot : SLOTS) {
			if (slot.id.equals(id)) return slot;
		}
		throw new IllegalArgumentException("No particle element " + id);
	}

	/** For tests: puts another element in a slot, whose id still counts for the switch and the veil. Null puts the real one back. */
	public static void test(String id, @Nullable ParticleElement element) {
		slot(id).put(element);
	}

	public static boolean failed(String id) {
		return slot(id).failed;
	}

	/** Calls of {@link ElementFrame#prepare} so far. */
	public static long frames() {
		return frames;
	}

	/** Render passes so far. */
	public static long draws() {
		return draws;
	}
}
