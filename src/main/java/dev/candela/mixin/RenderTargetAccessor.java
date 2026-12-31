package dev.candela.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderTarget.class)
public interface RenderTargetAccessor {
	@Accessor("colorTexture")
	void candela$setColor(GpuTexture texture);

	@Accessor("colorTextureView")
	void candela$setColorView(GpuTextureView view);

	@Accessor("depthTexture")
	void candela$setDepth(GpuTexture texture);

	@Accessor("depthTextureView")
	void candela$setDepthView(GpuTextureView view);
}
