package dev.candela.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.candela.material.MaterialPass;
import dev.candela.render.LightingRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(RenderSystem.class)
abstract class RenderSystemMixin {
	@ModifyVariable(method = "getCompiledPipeline", at = @At("HEAD"), argsOnly = true)
	private static RenderPipeline candela$redirect(RenderPipeline pipeline) {
		return LightingRenderer.redirect(MaterialPass.redirect(pipeline));
	}
}
