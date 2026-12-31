package dev.candela.mixin;

import dev.candela.Candela;
import dev.candela.Health;
import dev.candela.SettingsScreen;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VideoSettingsScreen.class)
abstract class VideoSettingsScreenMixin extends OptionsSubScreen {
	@Unique
	private static boolean candela$reported;

	private VideoSettingsScreenMixin(Screen lastScreen, Options options, Component title) {
		super(lastScreen, options, title);
	}

	@Inject(method = "addOptions", at = @At("HEAD"))
	private void candela$addButton(CallbackInfo ci) {
		this.list.addBig(SettingsScreen.openButton(this, 310));
		// Reached from the options menu although ours should have opened: see OptionsScreenMixin.
		if (!candela$reported && this.lastScreen instanceof OptionsScreen && Health.opensOurs()) {
			candela$reported = true;
			Candela.LOGGER.warn("Video Settings was not redirected to Candela's menu");
		}
	}
}
