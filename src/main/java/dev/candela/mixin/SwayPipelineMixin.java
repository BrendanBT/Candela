package dev.candela.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import dev.candela.weather.wind.SwayBinding;
import java.util.Map;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Declares the sway inputs in every terrain pipeline, the mod's variants included, as it is built. */
@Mixin(RenderPipeline.Builder.class)
abstract class SwayPipelineMixin {
	@Shadow @Final private Map<ShaderType, Identifier> shaders;

	@Shadow
	public abstract RenderPipeline.Builder withBindGroupLayout(BindGroupLayout layout);

	@Inject(method = "build", at = @At("HEAD"), require = 0)
	private void candela$declareSway(CallbackInfoReturnable<RenderPipeline> cir) {
		if (SwayBinding.isTerrain(this.shaders.get(ShaderType.VERTEX)) && SwayBinding.bindable()) {
			// The layouts are a set, so a copied layout is not added twice.
			this.withBindGroupLayout(SwayBinding.LAYOUT);
		}
	}
}
