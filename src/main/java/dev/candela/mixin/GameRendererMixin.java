package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.debug.WindOverlay;
import dev.candela.material.MaterialPass;
import dev.candela.render.LightingRenderer;
import dev.candela.render.HdrOutput;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import dev.candela.render.Upscaler;
import dev.candela.render.WaterPass;
import java.util.List;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Shadow
	@Final
	private RenderTarget mainRenderTarget;
	@Shadow
	@Final
	private List<PostChain> appliedPostEffects;

	@ModifyReturnValue(method = "lightmap", at = @At("RETURN"))
	private GpuTextureView candela$lightShare(GpuTextureView lightmap) {
		return MaterialPass.redirectLightmap(lightmap, WaterPass.capturing());
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void candela$resetOutput(CallbackInfo ci) {
		HdrOutput.begin();
	}

	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
	private void candela$beforeUi(CallbackInfo ci) {
		HdrOutput.beforeUi(mainRenderTarget);
	}

	/** The level's final projection, including view bobbing and nausea. */
	@ModifyArg(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;")
	)
	private Matrix4f candela$projection(Matrix4f projection) {
		// Post effects, like seeing through a creeper's eyes, need depth at full size.
		Matrix4f shifted = Upscaler.jitter(projection, this.mainRenderTarget, this.appliedPostEffects.isEmpty());
		LightingRenderer.setProjection(shifted);
		dev.candela.render.water.Surf.projection(shifted);
		WindOverlay.projection(projection);
		return shifted;
	}

	/** The world may be drawn smaller than the window. The hand and everything after it are not. */
	@WrapOperation(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Z)V")
	)
	private void candela$upscale(LevelRenderer level, GraphicsResourceAllocator resources, boolean outline, CameraRenderState camera, GpuBufferSlice fog, boolean consistentDepth, Operation<Void> draw) {
		Upscaler.begin(this.mainRenderTarget);
		try {
			draw.call(level, resources, outline, camera, fog, consistentDepth);
		} finally {
			Upscaler.end(this.mainRenderTarget, camera.viewRotationMatrix, camera.pos);
		}
		WindOverlay.draw(this.mainRenderTarget, camera.viewRotationMatrix, camera.pos);
	}
}
