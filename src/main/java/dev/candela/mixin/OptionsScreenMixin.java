package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.candela.Health;
import dev.candela.SettingsScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Video Settings opens Candela's menu. Where it does not, or a mod may have replaced it, a button of our own is here. */
@Mixin(OptionsScreen.class)
abstract class OptionsScreenMixin {
	@Unique
	private Button candela$button;

	@Inject(
		method = "init",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/layouts/HeaderAndFooterLayout;addToContents(Lnet/minecraft/client/gui/layouts/LayoutElement;)Lnet/minecraft/client/gui/layouts/LayoutElement;")
	)
	private void candela$addButton(CallbackInfo ci, @Local GridLayout.RowHelper rows) {
		candela$button = rows.addChild(SettingsScreen.openButton((Screen) (Object) this, 308), 2);
	}

	// Runs after init and again each time the screen is returned to, as Candela may have been switched since.
	@Inject(method = "repositionElements", at = @At("HEAD"))
	private void candela$showButton(CallbackInfo ci) {
		if (candela$button != null) candela$button.setVisible(!Health.opensOurs() || FabricLoader.getInstance().isModLoaded("sodium"));
	}

	/** The supplier behind the Video Settings button. Its name may change with the game, so it must not be required. */
	@ModifyReturnValue(method = "lambda$init$2", at = @At("RETURN"), require = 0)
	private Screen candela$ourMenu(Screen original) {
		return original instanceof VideoSettingsScreen && Health.opensOurs() ? new SettingsScreen((Screen) (Object) this) : original;
	}
}
