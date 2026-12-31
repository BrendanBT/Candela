package dev.candela.mixin;

import dev.candela.SettingsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.WidgetTooltipHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Candela's menu shows tooltips in its preview panel, so none pop up over the rows. */
@Mixin(WidgetTooltipHolder.class)
abstract class WidgetTooltipHolderMixin {
	@Inject(method = "refreshTooltipForNextRenderPass", at = @At("HEAD"), cancellable = true)
	private void candela$panelShowsIt(CallbackInfo info) {
		if (Minecraft.getInstance().gui.screen() instanceof SettingsScreen) info.cancel();
	}
}
