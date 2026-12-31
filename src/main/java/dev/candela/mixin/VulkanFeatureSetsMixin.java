package dev.candela.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets;
import com.mojang.renderpearl.backend.vulkan.init.FeatureSet;
import dev.candela.gpu.RayTracingFeatures;
import dev.candela.gpu.UpscalerFeatures;
import java.util.HashSet;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Asks the game to also enable ray tracing and what the upscalers need on its own device. Optional: unsupported GPUs just skip it. */
@Mixin(VulkanFeatureSets.class)
abstract class VulkanFeatureSetsMixin {
	@Inject(method = "optionalFeatureSets", at = @At("RETURN"), cancellable = true)
	private static void candela$addRayTracing(CallbackInfoReturnable<Set<FeatureSet>> cir) {
		Set<FeatureSet> sets = new HashSet<>(cir.getReturnValue());
		sets.add(new FeatureSet("Candela HDR metadata", Set.of("VK_EXT_hdr_metadata"), Set.of()));
		sets.add(RayTracingFeatures.RAY_QUERY);
		sets.addAll(UpscalerFeatures.ALL);
		cir.setReturnValue(sets);
	}
}
