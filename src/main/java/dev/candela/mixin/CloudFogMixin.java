package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.candela.weather.cloud.SpanClouds;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Inside a cloud or fog of the simulated sky the world fades into the game's fog, so cloud and fog are one thing. The
 * thickest leaves sight well beyond 24 blocks, and there is none under a roof.
 */
@Mixin(value = FogRenderer.class, priority = 950)
abstract class CloudFogMixin {
	private static final float THICKEST_START = 4;
	private static final float THICKEST_END = 56;

	@ModifyReturnValue(method = "setupFog", at = @At("RETURN"))
	private FogData candela$inCloud(FogData fog) {
		float amount = SpanClouds.fogged();
		if (amount <= 0) return fog;
		fog.environmentalStart = Mth.lerp(amount, Math.min(fog.environmentalStart, 512), THICKEST_START);
		// Ratios, not differences, so light mist stays light.
		fog.environmentalEnd = candela$nearer(amount, fog.environmentalEnd, THICKEST_END);
		fog.skyEnd = candela$nearer(amount, fog.skyEnd, THICKEST_END * 2);
		fog.cloudEnd = candela$nearer(amount, fog.cloudEnd, THICKEST_END * 4);
		return fog;
	}

	private static float candela$nearer(float amount, float far, float near) {
		float from = Math.clamp(far, near, 1024);
		return (float) (from * Math.pow(near / from, amount));
	}
}
