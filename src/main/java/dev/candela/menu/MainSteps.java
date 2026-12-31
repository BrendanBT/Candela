package dev.candela.menu;

import dev.candela.Quality;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * What the two main controls of the Quality tab set. The shown step is worked out from the quality options alone, so
 * nothing extra is saved and strengths, ranges and switches of taste leave it as it is. Needs no game: options are read by their config names, renderClouds by its options.txt name.
 */
public final class MainSteps {
	/** Any amount but none. */
	private static final String ON = "on";

	public enum Control {
		WEATHER(List.of("minecraft", "low", "medium", "high", "extreme"), List.of(
			row("clouds", "off", "low", "medium", "high", "ultra"),
			row("local_weather", "false", "true", "true", "true", "true"),
			// Minecraft leaves the player's own cloud choice, off included.
			row("renderClouds", null, "fancy|fast", "fancy|fast", "fancy|fast", "fancy|fast"),
			row("rain", "off", "low", "medium", "high", "ultra"),
			row("precipitation", null, "true", "true", "true", "true"),
			row("particle_density", null, ON, ON, ON, ON),
			row("weather", "off", "low", "medium", "high", "ultra"),
			row("wind_sway", "false", "true", "true", "true", "true")),
			List.of("clouds", "rain", "weather")),

		VOLUMETRICS(List.of("off", "low", "medium", "high", "extreme"), List.of(
			row("volumetric_quality", "off", "low", "medium", "high", "ultra"),
			row("god_rays", "off", "low", "medium", "high", "ultra"),
			row("volumetrics", null, ON, ON, ON, ON),
			row("shaft_range", null, "48", "48|64", "64", "96|64"),
			row("trace_shafts", null, "false", "false", null, null)
			// Fog, haze and mist from the weather model go here, one row each.
		), List.of("volumetric_quality", "god_rays"));

		private final List<String> steps;
		private final List<Row> rows;

		/** The quality options that decide the step, the one that settles a tie first. */
		private final List<String> deciding;

		Control(List<String> steps, List<Row> rows, List<String> deciding) {
			this.steps = steps;
			this.rows = rows;
			this.deciding = deciding;
		}

		/** Names of the steps, lowest first. */
		public List<String> steps() {
			return this.steps;
		}

		public List<String> keys() {
			return this.rows.stream().map(Row::key).toList();
		}

		/** The step most quality options are on; on a tie the first of them decides. */
		public int step(UnaryOperator<String> read) {
			if (noFog(read)) return 0;
			int best = level(read, this.deciding.getFirst());
			for (String key : this.deciding) {
				if (count(read, level(read, key)) > count(read, best)) best = level(read, key);
			}
			return best;
		}

		/** Whether a quality option is off the step shown. */
		public boolean adjusted(UnaryOperator<String> read) {
			return !noFog(read) && count(read, step(read)) < this.deciding.size();
		}

		/** No fog strength is no volumetrics, whatever the quality says. */
		private boolean noFog(UnaryOperator<String> read) {
			return this.keys().contains("volumetrics") && read.apply("volumetrics").equals("0");
		}

		private long count(UnaryOperator<String> read, int level) {
			return this.deciding.stream().filter(key -> level(read, key) == level).count();
		}

		/** The options to write for a step. One that already agrees keeps its value. */
		public Map<String, String> changes(int step, UnaryOperator<String> read) {
			Map<String, String> changes = new LinkedHashMap<>();
			for (Row row : this.rows) {
				String want = row.values()[step];
				if (!matches(want, read.apply(row.key()))) changes.put(row.key(), want.equals(ON) ? "100" : want.split("\\|")[0]);
			}
			return changes;
		}
	}

	/** Null takes anything; the first of several is what gets written. */
	private record Row(String key, String[] values) {
	}

	private MainSteps() {
	}

	/** Off, Low, Medium, High and Ultra, as the steps are numbered. */
	private static int level(UnaryOperator<String> read, String key) {
		return Quality.valueOf(read.apply(key).toUpperCase(Locale.ROOT)).ordinal();
	}

	private static Row row(String key, String... values) {
		return new Row(key, values);
	}

	private static boolean matches(String want, String now) {
		if (want == null) return true;
		if (want.equals(ON)) return !now.equals("0");
		return List.of(want.split("\\|")).contains(now);
	}
}
