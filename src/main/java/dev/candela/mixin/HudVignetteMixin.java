package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.candela.Settings;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Hud.class)
abstract class HudVignetteMixin {
	/**
	 * The game darkens the screen edges in dim places, which HDR shows as dark corners. Without brightness the
	 * same draw keeps only the red world border warning.
	 */
	@ModifyExpressionValue(method = "extractVignette", at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/Hud;vignetteBrightness:F"))
	private float candela$noDarkCorners(float brightness) {
		return Settings.enabled ? 0.0F : brightness;
	}
}
