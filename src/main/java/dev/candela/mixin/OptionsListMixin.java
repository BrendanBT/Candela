package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.candela.SettingsScreen;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The game centres rows on the screen. Candela's menu has a panel beside them, so there they are centred on the list. */
@Mixin(targets = {"net.minecraft.client.gui.components.OptionsList$Entry", "net.minecraft.client.gui.components.OptionsList$HeaderEntry"})
abstract class OptionsListMixin {
	@ModifyExpressionValue(method = "extractContent", at = @At(value = "FIELD", target = "Lnet/minecraft/client/gui/screens/Screen;width:I"))
	private int candela$rowsBesidePanel(int width) {
		return Minecraft.getInstance().gui.screen() instanceof SettingsScreen menu ? menu.rowsWidth() : width;
	}
}
