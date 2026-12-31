package dev.candela.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.render.PhysicalSky;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.MoonPhase;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Under the physical sky its picture takes the disc's place, and the sunset fan is left out. */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
	@Unique
	private float candela$sunAngle;

	@Inject(method = "render", at = @At("HEAD"))
	private void candela$angle(SkyRenderState state, RenderPass pass, Vector4f fog, CallbackInfo ci) {
		candela$sunAngle = state.sunAngle;
	}

	@Inject(method = "renderSkyDisc", at = @At("HEAD"), cancellable = true)
	private void candela$disc(RenderPass pass, Vector3fc colour, CallbackInfo ci) {
		if (PhysicalSky.draw(pass)) ci.cancel();
	}

	@Inject(method = "renderSunriseAndSunset", at = @At("HEAD"), cancellable = true)
	private void candela$fan(RenderPass pass, PoseStack pose, float sunAngle, Vector4fc colour, CallbackInfo ci) {
		if (PhysicalSky.ready()) ci.cancel();
	}

	/** The game's flat floor below the horizon, in its own fog colour, would cut the sky off. */
	@Inject(method = "renderSkyOccluder", at = @At("HEAD"), cancellable = true)
	private void candela$floor(RenderPass pass, Vector4f fog, CallbackInfo ci) {
		if (PhysicalSky.ready()) ci.cancel();
	}

	/** The fourth float: how strongly sun, moon and stars are drawn. */
	@ModifyVariable(method = "renderSunMoonAndStars", at = @At("HEAD"), argsOnly = true, ordinal = 3)
	private float candela$through(float strength) {
		return PhysicalSky.celestial(strength, candela$sunAngle);
	}
}
