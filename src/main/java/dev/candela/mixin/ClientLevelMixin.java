package dev.candela.mixin;

import dev.candela.distant.ChunkWatcher;
import dev.candela.render.LightingRenderer;
import dev.candela.weather.cave.CaveWatch;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Inject(method = "setBlocksDirty", at = @At("HEAD"))
	private void candela$blockChanged(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
		LightingRenderer.blockChanged(pos, oldState, newState);
		dev.candela.weather.falls.Falls.blockChanged(pos);
		ChunkWatcher.edited((ClientLevel) (Object) this, pos);
		CaveWatch.blockChanged(pos);
	}
}
