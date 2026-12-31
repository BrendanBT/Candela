package dev.candela.material;

import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.Candela;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;

/** The frame's solid particle groups, drawn again into the material targets so they are lit like plants. */
public final class ParticleMarks {
	private record Group(QuadParticleFeatureRenderer renderer, FeatureFrameContext context, int index) {
	}

	private static final List<Group> GROUPS = new ArrayList<>();
	private static boolean warned;
	/** For tests: leaves the particles unmarked. */
	public static boolean off;
	/** For tests: groups drawn by the last material pass. */
	public static int drawn;

	public static void record(QuadParticleFeatureRenderer renderer, FeatureFrameContext context, int index) {
		GROUPS.add(new Group(renderer, context, index));
	}

	public static void clear() {
		GROUPS.clear();
	}

	static void draw(RenderPass pass) {
		drawn = 0;
		if (off) {
			return;
		}
		try {
			for (Group group : GROUPS) {
				group.renderer.executeGroup(group.context, null, pass, group.index, List.of(), false);
				drawn++;
			}
		} catch (IllegalStateException e) {
			// A missing pipeline is found after the game opened its debug group, and an open one fails the pass.
			pass.popDebugGroup();
			clear();
			if (!warned) {
				warned = true;
				Candela.LOGGER.warn("Particles could not be marked", e);
			}
		}
	}
}
