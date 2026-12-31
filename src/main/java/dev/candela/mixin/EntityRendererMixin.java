package dev.candela.mixin;

import dev.candela.render.LightingRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
	/** No dark circle under something that already throws a real shadow. */
	@Inject(method = "finalizeRenderState", at = @At("TAIL"))
	private void candela$dropBlobShadow(Entity entity, EntityRenderState state, CallbackInfo ci) {
		if (LightingRenderer.hasRealShadow(entity)) {
			state.shadowPieces.clear();
		}
	}
}
