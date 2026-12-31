package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.candela.world.SurfaceSky;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeProbe;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The sky's colour under the ground, see {@link SurfaceSky}. */
@Mixin(EnvironmentAttributeProbe.class)
abstract class EnvironmentAttributeProbeMixin {
	@Inject(method = "tick", at = @At("TAIL"))
	private void candela$followSurface(Level level, Vec3 position, CallbackInfo info) {
		SurfaceSky.tick((EnvironmentAttributeProbe) (Object) this, level, position);
	}

	@ModifyReturnValue(method = "getValue", at = @At("RETURN"))
	private Object candela$skyFromSurface(Object value, EnvironmentAttribute<Object> attribute, float partial) {
		return SurfaceSky.choose((EnvironmentAttributeProbe) (Object) this, attribute, partial, value);
	}
}
