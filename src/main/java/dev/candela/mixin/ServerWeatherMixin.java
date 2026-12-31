package dev.candela.mixin;

import dev.candela.weather.server.SeededTimers;
import dev.candela.weather.server.TimerKind;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Only the random weather lengths come from our seeded sequence. Vanilla still counts, switches, saves and sends.
 */
@Mixin(ServerLevel.class)
public abstract class ServerWeatherMixin {
	private static final String CYCLE = "advanceWeatherCycle";
	private static final String SAMPLE = "Lnet/minecraft/util/valueproviders/IntProvider;sample(Lnet/minecraft/util/RandomSource;)I";

	@Redirect(method = CYCLE, at = @At(value = "INVOKE", target = SAMPLE, ordinal = 0))
	private int candela$thunderDuration(IntProvider provider, RandomSource random) {
		return candela$draw(TimerKind.THUNDER_DURATION, provider, random);
	}

	@Redirect(method = CYCLE, at = @At(value = "INVOKE", target = SAMPLE, ordinal = 1))
	private int candela$thunderDelay(IntProvider provider, RandomSource random) {
		return candela$draw(TimerKind.THUNDER_DELAY, provider, random);
	}

	@Redirect(method = CYCLE, at = @At(value = "INVOKE", target = SAMPLE, ordinal = 2))
	private int candela$rainDuration(IntProvider provider, RandomSource random) {
		return candela$draw(TimerKind.RAIN_DURATION, provider, random);
	}

	@Redirect(method = CYCLE, at = @At(value = "INVOKE", target = SAMPLE, ordinal = 3))
	private int candela$rainDelay(IntProvider provider, RandomSource random) {
		return candela$draw(TimerKind.RAIN_DELAY, provider, random);
	}

	private int candela$draw(TimerKind kind, IntProvider provider, RandomSource random) {
		return SeededTimers.next(((ServerLevel) (Object) this).getServer(), kind, provider, random);
	}
}
