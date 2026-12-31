package dev.candela.mixin;

import dev.candela.distant.WorldMap;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLoadingScreen.class)
abstract class LevelLoadingScreenMixin extends Screen {
	@Unique
	private boolean candela$map;

	private LevelLoadingScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void candela$followGenerator(CallbackInfo ci) {
		this.candela$map = WorldMap.tick();
	}

	/** Replaces the game's progress display while the map is up. Buttons are already drawn at this point. */
	@Inject(
		method = "extractRenderState",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", shift = At.Shift.AFTER),
		cancellable = true
	)
	private void candela$showMap(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (this.candela$map) {
			WorldMap.extract(graphics, this.font, this.width, this.height);
			ci.cancel();
		}
	}
}
