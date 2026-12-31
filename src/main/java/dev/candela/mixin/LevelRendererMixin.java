package dev.candela.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.distant.FarTerrain;
import dev.candela.render.LightingRenderer;
import dev.candela.render.WaterPass;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow @Final private LevelTargetBundle targets;
	@Shadow @Final private LevelRenderState levelRenderState;

	@Inject(
		method = "render",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;addMainPass(Lcom/mojang/blaze3d/framegraph/FrameGraphBuilder;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Z)V", shift = At.Shift.AFTER)
	)
	private void candela$addPasses(CallbackInfo ci, @Local FrameGraphBuilder frame, @Local ChunkSectionsToRender terrain) {
		LightingRenderer.addToFrame(frame, this.targets, this.levelRenderState, terrain);
	}

	@Inject(method = "executeWaterMask", at = @At("TAIL"))
	private void candela$captureWater(CallbackInfo ci) {
		WaterPass.capture(this.targets.waterMask.get());
	}

	@Inject(method = "executeSolid", at = @At("TAIL"))
	private void candela$drawDistant(CallbackInfo ci, @Local(argsOnly = true) RenderPass pass) {
		FarTerrain.draw(pass);
	}
}
