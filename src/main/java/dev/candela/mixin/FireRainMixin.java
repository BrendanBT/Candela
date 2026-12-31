package dev.candela.mixin;

import dev.candela.weather.server.RainGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Rain puts out the fire it falls on, wherever the player stands. */
@Mixin(FireBlock.class)
public abstract class FireRainMixin {
	@Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
	private boolean candela$rainsHere(ServerLevel level, BlockState state, ServerLevel world, BlockPos pos, RandomSource random) {
		return RainGrid.INSTANCE.wet(level, pos.getX(), pos.getZ(), level.isRaining());
	}
}
