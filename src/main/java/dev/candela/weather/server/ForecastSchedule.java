package dev.candela.weather.server;

import dev.candela.weather.forecast.Forecast;
import java.util.ArrayList;
import java.util.List;

/** Runs a copy of vanilla's weather timers forward to find the coming switches. */
public final class ForecastSchedule {
	/** The {@code ahead}-th length of a kind that has not been drawn yet, from 0. */
	public interface Lengths {
		int of(TimerKind kind, int ahead);
	}

	/** Vanilla's saved weather timers. */
	public record Timers(int clear, int thunder, int rain, boolean thundering, boolean raining) {
	}

	private static final int MAX_EVENTS = 64;

	private final Lengths lengths;
	private final int[] ahead = new int[TimerKind.values().length];
	private int clear;
	private int thunder;
	private int rain;
	private boolean thundering;
	private boolean raining;
	private long ticks;

	private ForecastSchedule(Timers start, Lengths lengths) {
		this.lengths = lengths;
		clear = start.clear;
		thunder = start.thunder;
		rain = start.rain;
		thundering = start.thundering;
		raining = start.raining;
	}

	/** The next {@code count} switches. {@code cycles} is how many times a game tick runs the timers. */
	public static List<Forecast.Step> next(Timers start, long gameTime, int cycles, int count, Lengths lengths) {
		ForecastSchedule schedule = new ForecastSchedule(start, lengths);
		List<Forecast.Step> steps = new ArrayList<>();
		for (int i = 0; i < MAX_EVENTS && steps.size() < count; i++) {
			boolean wasRaining = schedule.raining;
			boolean wasThundering = schedule.thundering;
			schedule.advance();
			if (schedule.raining != wasRaining || schedule.thundering != wasThundering) {
				long at = gameTime + (schedule.ticks + cycles - 1) / cycles;
				steps.add(new Forecast.Step(at, schedule.raining, schedule.thundering));
			}
			schedule.finishClear();
		}
		return steps;
	}

	/** One vanilla tick, after skipping the ticks in which nothing but counting happens. */
	private void advance() {
		if (clear > 0) {
			ticks++;
			clear--;
			thunder = thundering ? 0 : 1;
			rain = raining ? 0 : 1;
			thundering = false;
			raining = false;
			return;
		}
		int idle = Math.max(0, Math.min(thunder, rain) - 1);
		ticks += idle + 1;
		thunder -= idle;
		rain -= idle;
		tickThunder();
		tickRain();
	}

	/** The rest of a clear spell repeats the same tick. */
	private void finishClear() {
		if (clear > 0) {
			ticks += clear;
			clear = 0;
			thunder = 1;
			rain = 1;
		}
	}

	private void tickThunder() {
		if (thunder > 0) {
			if (--thunder == 0) {
				thundering = !thundering;
			}
		} else {
			thunder = draw(thundering ? TimerKind.THUNDER_DURATION : TimerKind.THUNDER_DELAY);
		}
	}

	private void tickRain() {
		if (rain > 0) {
			if (--rain == 0) {
				raining = !raining;
			}
		} else {
			rain = draw(raining ? TimerKind.RAIN_DURATION : TimerKind.RAIN_DELAY);
		}
	}

	private int draw(TimerKind kind) {
		return lengths.of(kind, ahead[kind.ordinal()]++);
	}
}
