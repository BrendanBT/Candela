package dev.candela.mixin;

import dev.candela.Settings;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** The recipe toast uses dark lettering on a light grey sprite. */
@Mixin(RecipeToast.class)
abstract class RecipeToastMixin {
	@ModifyArg(method = "extractRenderState", index = 4, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIIZ)V"))
	private int candela$contrast(int color) {
		if (!Settings.darkUi) return color;
		return color == 0xff000000 ? 0xffffffff : 0xffffcaff;
	}
}
