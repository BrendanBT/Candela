package dev.candela.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.material.MaterialPass;
import dev.candela.material.ParticleMarks;
import java.util.List;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import net.minecraft.client.renderer.oit.OitStage;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Notes each solid particle group the game draws. */
@Mixin(QuadParticleFeatureRenderer.class)
abstract class ParticleMarkDrawMixin {
	@Inject(method = "executeGroup", at = @At("HEAD"))
	private void candela$record(FeatureFrameContext context, @Nullable OitStage stage, RenderPass pass, int index,
		List<QuadParticleFeatureRenderer.Submit> submits, boolean strictlyOrdered, CallbackInfo ci) {
		// The capturing test stops the replay from adding to the list it walks.
		if (stage == null && !MaterialPass.capturing() && !submits.isEmpty() && !submits.getFirst().translucent()) {
			ParticleMarks.record((QuadParticleFeatureRenderer) (Object) this, context, index);
		}
	}
}
