package dev.candela.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.weather.wind.SwayBound;
import dev.candela.weather.wind.SwayUniforms;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Writes the sway inputs when a frame's terrain draws are prepared and binds them in every pass that draws them. */
@Mixin(ChunkSectionsToRender.class)
abstract class SwayDrawMixin implements SwayBound {
	@Inject(method = "<init>", at = @At("TAIL"), require = 0)
	private void candela$prepareSway(CallbackInfo ci) {
		SwayUniforms.prepare();
	}

	@Inject(method = "renderLayers", at = @At("HEAD"), require = 0)
	private void candela$bindSway(CallbackInfo ci, @Local(argsOnly = true) RenderPass pass) {
		SwayUniforms.bind(pass);
	}
}
