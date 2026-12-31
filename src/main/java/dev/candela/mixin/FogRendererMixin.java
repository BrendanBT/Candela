package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.distant.FarTerrain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Real terrain must not fade out at the render distance while land continues behind it. */
@Mixin(value = FogRenderer.class, priority = 900)
abstract class FogRendererMixin {
	@ModifyReturnValue(method = "setupFog", at = @At("RETURN"))
	private FogData candela$seeFurther(FogData fog) {
		if (FarTerrain.active()) {
			fog.renderDistanceStart = 1.0E6F;
			fog.renderDistanceEnd = 2.0E6F;
		}
		// Under water core/water.fsh fades the world itself. The game's fog, bright blue once the eyes have adjusted,
		// would be lit again as if it were a surface. Blindness and darkness keep their fog.
		Minecraft client = Minecraft.getInstance();
		if (Settings.enabled && Feature.WATER.on() && client.gameRenderer.mainCamera().getFogType() == FogType.WATER
				&& client.player != null && !client.player.hasEffect(MobEffects.BLINDNESS) && !client.player.hasEffect(MobEffects.DARKNESS)) {
			fog.environmentalStart = 1.0E6F;
			fog.environmentalEnd = 2.0E6F;
		}
		return fog;
	}

	/**
	 * The game darkens its fog colour near the bottom of the world, and the sky fades into that colour: from the floor of
	 * a ravine the whole sky turns grey. Under an open sky the darkening now starts only below the world, in the real void.
	 */
	@ModifyExpressionValue(method = "computeFogColor", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/multiplayer/ClientLevel$ClientLevelData;voidDarknessOnsetRange()F"))
	private float candela$skyFromDeepDown(float range) {
		Minecraft client = Minecraft.getInstance();
		if (!Settings.enabled || client.level == null) return range;
		int sky = client.level.getBrightness(LightLayer.SKY, client.gameRenderer.mainCamera().blockPosition());
		return Mth.lerp(Math.clamp(sky / 4.0F, 0.0F, 1.0F), range, Math.min(range, 1.0F));
	}
}
