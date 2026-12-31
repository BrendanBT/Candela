package dev.candela.weather.server;

import dev.candela.mixin.ServerLevelTimersAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.valueproviders.IntProvider;

/** Vanilla's four random weather lengths, in the order advanceWeatherCycle draws them. */
public enum TimerKind {
	THUNDER_DURATION, THUNDER_DELAY, RAIN_DURATION, RAIN_DELAY;

	/** Vanilla's own range and odds. */
	public IntProvider provider() {
		return switch (this) {
			case THUNDER_DURATION -> ServerLevel.THUNDER_DURATION;
			case THUNDER_DELAY -> ServerLevelTimersAccessor.candela$thunderDelay();
			case RAIN_DURATION -> ServerLevel.RAIN_DURATION;
			case RAIN_DELAY -> ServerLevel.RAIN_DELAY;
		};
	}
}
