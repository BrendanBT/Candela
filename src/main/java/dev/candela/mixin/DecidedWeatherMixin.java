package dev.candela.mixin;

import dev.candela.weather.server.RainGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where Candela decides, the weather cycle's outcome is the grid's at the player, and what falls or strikes at a place
 * asks about that place.
 */
@Mixin(ServerLevel.class)
public abstract class DecidedWeatherMixin {
	@Unique private static final String LEVEL_RAINS = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z";

	@Inject(method = "advanceWeatherCycle", at = @At("HEAD"))
	private void candela$decide(CallbackInfo ci) {
		ServerLevel level = (ServerLevel) (Object) this;
		boolean[] decided = RainGrid.INSTANCE.decision(level);
		if (decided == null) return;
		// Two ticks left on each timer: the game counts one down and switches nothing.
		var data = level.getWeatherData();
		data.setClearWeatherTime(0);
		data.setRainTime(2);
		data.setThunderTime(2);
		data.setRaining(decided[0]);
		data.setThundering(decided[1]);
	}

	/** Over 200 ticks, not the game's 100. */
	@ModifyConstant(method = "advanceWeatherCycle", constant = @Constant(floatValue = 0.01F))
	private float candela$slower(float step) {
		return RainGrid.INSTANCE.decision((ServerLevel) (Object) this) == null ? step : step / 2;
	}

	@Inject(method = "resetWeatherCycle", at = @At("HEAD"), cancellable = true)
	private void candela$slept(CallbackInfo ci) {
		if (!RainGrid.INSTANCE.simulates(((ServerLevel) (Object) this).getServer())) return;
		ci.cancel();
	}

	/** The weather's clock skips with the day clock. */
	@Redirect(method = "tick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/clock/ServerClockManager;moveToTimeMarker(Lnet/minecraft/core/Holder;Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/world/clock/ServerClockManager$MoveResult;"))
	private ServerClockManager.MoveResult candela$night(ServerClockManager clocks, Holder<WorldClock> clock,
			ResourceKey<ClockTimeMarker> marker) {
		ServerLevel level = (ServerLevel) (Object) this;
		long before = level.getOverworldClockTime();
		var result = clocks.moveToTimeMarker(clock, marker);
		RainGrid.INSTANCE.slept(level.getServer(), level.getOverworldClockTime() - before);
		return result;
	}

	@Redirect(method = "tickPrecipitation", at = @At(value = "INVOKE", target = LEVEL_RAINS))
	private boolean candela$fallsHere(ServerLevel level, BlockPos pos) {
		return RainGrid.INSTANCE.wet(level, pos.getX(), pos.getZ(), level.isRaining());
	}

	@Redirect(method = "tickThunder", at = @At(value = "INVOKE", target = LEVEL_RAINS))
	private boolean candela$rainsOnChunk(ServerLevel level, LevelChunk chunk) {
		ChunkPos pos = chunk.getPos();
		return RainGrid.INSTANCE.wet(level, pos.getMinBlockX() + 8, pos.getMinBlockZ() + 8, level.isRaining());
	}

	@Redirect(method = "tickThunder", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerLevel;isThundering()Z"))
	private boolean candela$stormsOnChunk(ServerLevel level, LevelChunk chunk) {
		ChunkPos pos = chunk.getPos();
		return RainGrid.INSTANCE.storming(level, pos.getMinBlockX() + 8, pos.getMinBlockZ() + 8, level.isThundering());
	}
}
