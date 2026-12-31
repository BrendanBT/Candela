package dev.candela.weather.feed;

import dev.candela.weather.forecast.Forecast;
import dev.candela.weather.model.Outlook;
import java.util.ArrayList;
import java.util.List;

/**
 * The server's forecast plus the switches that have just passed, so that skies can clear after rain. Updated on the
 * client thread; {@link #outlook} is an unchanging copy for the worker. Without a forecast it is empty and the
 * simulation goes by the game's rain and thunder levels only.
 */
public final class SwitchLog {
	/** Passed switches that are kept. */
	private static final int KEPT = 4;
	/** How long the game's levels may lag behind a switch. */
	private static final int LAG = 200;

	private final List<Forecast.Step> past = new ArrayList<>();
	private List<Forecast.Step> ahead = List.of();
	private volatile Outlook outlook = Outlook.UNKNOWN;

	public Outlook outlook() {
		return outlook;
	}

	public void update(long now, Forecast forecast, float rain, float thunder) {
		if (!forecast.known()) {
			past.clear();
			ahead = List.of();
			outlook = Outlook.UNKNOWN;
			return;
		}
		// Time set back: what was remembered is now ahead.
		past.removeIf(step -> step.gameTime() > now);
		for (Forecast.Step step : ahead) {
			if (step.gameTime() <= now) add(step);
		}
		ahead = forecast.steps().stream().filter(step -> step.gameTime() > now).toList();
		observe(now, rain, thunder);
		List<Forecast.Step> all = new ArrayList<>(past);
		all.addAll(ahead);
		outlook = copy(List.copyOf(all));
	}

	/** A change by command passes no forecast step, so it is taken from the levels once they are clear. */
	private void observe(long now, float rain, float thunder) {
		if (rain > 0.1F && rain < 0.9F) return;
		boolean raining = rain >= 0.9F, thundering = raining && thunder >= 0.5F;
		if (past.isEmpty()) {
			if (raining) add(new Forecast.Step(now, true, thundering));
			return;
		}
		Forecast.Step last = past.getLast();
		if (last.raining() != raining && now - last.gameTime() > LAG) add(new Forecast.Step(now, raining, thundering));
	}

	private void add(Forecast.Step step) {
		past.add(step);
		while (past.size() > KEPT) past.removeFirst();
	}

	private static Outlook copy(List<Forecast.Step> steps) {
		return new Outlook() {
			@Override
			public int count() {
				return steps.size();
			}

			@Override
			public long time(int index) {
				return steps.get(index).gameTime();
			}

			@Override
			public boolean raining(int index) {
				return steps.get(index).raining();
			}

			@Override
			public boolean thundering(int index) {
				return steps.get(index).thundering();
			}
		};
	}
}
