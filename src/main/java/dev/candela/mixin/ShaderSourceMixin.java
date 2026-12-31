package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.candela.weather.ShaderPatch;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Every shader file passes through here once per reload, Sodium's included, before anything compiles it. */
@Mixin(ShaderManager.class)
abstract class ShaderSourceMixin {
	@ModifyExpressionValue(
		method = "loadShader",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/resources/Resource;readAllAsString()Ljava/lang/String;")
	)
	private static String candela$patch(String source, @Local(argsOnly = true) Identifier file) {
		return ShaderPatch.load(file.toString(), source);
	}
}
