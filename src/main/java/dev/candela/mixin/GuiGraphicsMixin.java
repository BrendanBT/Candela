package dev.candela.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Settings;
import dev.candela.render.GreyTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(GuiGraphicsExtractor.class)
abstract class GuiGraphicsMixin {
	@ModifyVariable(method = "innerBlit(Lnet/minecraft/client/gui/GuiPipeline;Lnet/minecraft/resources/Identifier;IIIIFFFFI)V", at = @At("HEAD"), argsOnly = true)
	private GuiPipeline candela$panels(GuiPipeline pipeline, @Local(argsOnly = true) Identifier id) {
		if (!Settings.darkUi || pipeline != GuiPipeline.TEXTURED || !GreyTheme.panel(id.getPath())) return pipeline;
		return id.getPath().startsWith("textures/gui/container/") ? GreyTheme.CONTAINER : GreyTheme.TEXTURED;
	}

	@ModifyVariable(method = "innerTiledBlit", at = @At("HEAD"), argsOnly = true)
	private GuiPipeline candela$tiles(GuiPipeline pipeline, @Local(argsOnly = true) GpuTextureView view) {
		return Settings.darkUi && pipeline == GuiPipeline.TEXTURED && view.texture().getLabel().contains("gui") ? GreyTheme.TEXTURED : pipeline;
	}

	@ModifyVariable(method = "innerFill", at = @At("HEAD"), argsOnly = true, ordinal = 4)
	private int candela$fill(int argb) {
		return Settings.darkUi ? GreyTheme.fill(argb) : argb;
	}

	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V", at = @At("HEAD"), argsOnly = true, ordinal = 2)
	private int candela$label(int argb) {
		return Settings.darkUi && (argb & 0xffffff) == 0x404040 ? (argb & 0xff000000) | 0xe5e5e5 : argb;
	}
}
