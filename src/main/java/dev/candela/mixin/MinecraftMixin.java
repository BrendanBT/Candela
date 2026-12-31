package dev.candela.mixin;

import dev.candela.perf.FrameLog;
import dev.candela.render.FrameGeneration;
import dev.candela.render.FramePacing;
import dev.candela.render.LowLatency;
import dev.candela.render.HdrOutput;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@ModifyArg(method = "renderFrame", index = 1, at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;blitFromTexture(Lcom/mojang/renderpearl/api/commands/CommandEncoder;Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V"))
	private GpuTextureView candela$present(GpuTextureView frame) {
		return HdrOutput.encode(frame);
	}

	@Inject(method = "run", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;pollEvents(Lcom/mojang/blaze3d/platform/SDLEventHandler;)V"))
	private void candela$pace(CallbackInfo ci) {
		Minecraft client = (Minecraft) (Object) this;
		if (client.getWindow().isIconified()) FrameLog.LIVE.pause();
		FramePacing.beforeInput(client);
	}

	/** Once for every frame that was really drawn, in a world or on a screen, after its pictures were counted. */
	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V", shift = At.Shift.AFTER))
	private void candela$mark(boolean tick, CallbackInfo ci) {
		FrameLog.LIVE.mark(System.nanoTime(), FrameGeneration.active(), FrameGeneration.presents);
	}

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render()V"))
	private void candela$beginRenderSubmit(boolean tick, CallbackInfo ci) {
		LowLatency.render();
		FramePacing.beginGpu();
	}

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
	private void candela$endRenderSubmit(boolean tick, CallbackInfo ci) {
		FramePacing.endGpu();
	}
}
