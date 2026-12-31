package dev.candela.mixin;

import dev.candela.material.MaterialAtlas;
import dev.candela.weather.wind.SwayAtlas;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureAtlas.class)
abstract class TextureAtlasMixin {
	@Shadow @Final private Identifier location;

	@Inject(method = "upload", at = @At("TAIL"))
	private void candela$loadMaterials(SpriteLoader.Preparations preparations, CallbackInfo ci) {
		if (this.location.equals(TextureAtlas.LOCATION_BLOCKS)) {
			MaterialAtlas.rebuild(preparations.regions().values(), preparations.width(), preparations.height(), preparations.mipLevel());
			SwayAtlas.rebuild(preparations.regions().values(), preparations.width(), preparations.height());
		}
	}
}
