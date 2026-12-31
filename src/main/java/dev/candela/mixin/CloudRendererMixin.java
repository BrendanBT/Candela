package dev.candela.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.weather.cloud.Clouds;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.renderer.CloudRenderer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swaps in the local weather's clouds, inside the game's own cloud pass. */
@Mixin(CloudRenderer.class)
public abstract class CloudRendererMixin {
	@Unique
	private boolean candela$replaced;

	@Shadow
	public abstract void markForRebuild();

	@Inject(method = "prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V", at = @At("HEAD"), cancellable = true)
	private void candela$prepare(int color, CloudStatus status, float height, int range, Vec3 camera, long gameTime, float partial,
			CallbackInfo info) {
		if (Clouds.prepare(color, status, height, range, camera, gameTime, partial)) {
			candela$replaced = true;
			info.cancel();
		} else if (candela$replaced) {
			candela$replaced = false;
			markForRebuild();
		}
	}

	@Inject(method = "render(Lnet/minecraft/client/CloudStatus;Lcom/mojang/renderpearl/api/commands/RenderPass;)V",
		at = @At("HEAD"), cancellable = true)
	private void candela$render(CloudStatus status, RenderPass pass, CallbackInfo info) {
		if (Clouds.render(status, pass)) info.cancel();
	}
}
