package dev.candela.preset;

import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.Quality;
import dev.candela.Settings;
import dev.candela.gpu.GpuCapabilities;
import dev.candela.rt.RayTracer;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

/**
 * Writes presets into the settings and takes them back. Renderers read the settings every frame, as after a change in the
 * settings screen, so nothing needs rebuilding by hand. Unowned settings are never written. The game's video options a
 * preset owns go through {@link #game} and only change when the player applies, resets or undoes.
 */
public final class PresetApplier {
	public static final long PATH_TRACING_BYTES = 9L << 30;
	/** Marks the game's options in the snapshot, where some share a name with a setting of ours. */
	private static final String GAME = "game.";

	/** Checks that run without the game put their own here. */
	public static GameValues game = new GameOptions();

	/** What a preset has to fit: the graphics card and the window. */
	public record Hardware(boolean rayQuery, long vramBytes, int width, int height) {
		public static Hardware current() {
			var window = Minecraft.getInstance().getWindow();
			return new Hardware(RayTracer.supported(), GpuCapabilities.detect().vramBytes(), window.getWidth(), window.getHeight());
		}
	}

	/** The player's pick, what this hardware runs of it, and whether a setting was changed since. */
	public record State(Preset picked, Preset applied, boolean custom) {
	}

	private PresetApplier() {
	}

	public static Path snapshotFile() {
		return Settings.FILE.resolveSibling("candela-before-preset.properties");
	}

	public static void apply(Preset pick, List<Preset> all, Hardware hardware) {
		remember(all, hardware);
		Preset applied = usable(pick, all, hardware);
		write(pick, applied, hardware);
		game.write(gameValues(applied));
	}

	/** Back to what suits the hardware. */
	public static void automatic(List<Preset> all, Hardware hardware) {
		remember(all, hardware);
		Settings.readOwned(new Properties());
		Settings.preset = null;
		Settings.presetWindow = null;
		Settings.save();
		Properties defaults = new Properties();
		defaults.putAll(GameValues.DEFAULTS);
		game.write(defaults);
	}

	/** False when there is nothing to go back to. */
	public static boolean undo() {
		Properties before = new Properties();
		try (Reader reader = Files.newBufferedReader(snapshotFile())) {
			before.load(reader);
		} catch (IOException | IllegalArgumentException e) {
			return false;
		}
		Settings.readOwned(before);
		Settings.preset = before.getProperty("preset");
		Settings.presetWindow = before.getProperty("preset_window");
		Settings.save();
		Properties values = new Properties();
		GameValues.DEFAULTS.keySet().forEach(key -> {
			String value = before.getProperty(GAME + key);
			if (value != null) values.setProperty(key, value);
		});
		game.write(values);
		try {
			Files.delete(snapshotFile());
		} catch (IOException e) {
			Candela.LOGGER.warn("Could not delete {}", snapshotFile(), e);
		}
		return true;
	}

	/** A config from stronger hardware gets the nearest preset that works. The pick stays stored. */
	public static void fit(List<Preset> all, Hardware hardware) {
		State state = state(all, hardware);
		if (state != null && state.picked() != state.applied() && matches(state.picked(), hardware)) {
			Candela.LOGGER.info("Preset {} needs more than this hardware has, using {}", state.picked().id(), state.applied().id());
			write(state.picked(), state.applied(), hardware);
		}
	}

	/** Derived by comparing. Null when no preset was picked. */
	public static @Nullable State state(List<Preset> all, Hardware hardware) {
		Preset picked = all.stream().filter(p -> p.id().equals(Settings.preset)).findFirst().orElse(null);
		if (picked == null) return null;
		Preset applied = usable(picked, all, hardware);
		// The pick's own values also count: what the hardware cannot do was not the player's change.
		// Each half on its own: a config fitted at start has our fallback beside the pick's game options.
		boolean ours = matches(applied, hardware) || matches(picked, hardware);
		boolean games = gameMatches(applied) || gameMatches(picked);
		return new State(picked, applied, !ours || !games);
	}

	/** The pick itself, or the nearest preset whose needs are met. */
	public static Preset usable(Preset pick, List<Preset> all, Hardware hardware) {
		if (meets(pick, hardware)) return pick;
		if (pick.features().get(Feature.PATH_TRACING) != Quality.OFF) {
			for (String id : List.of("amber_dusk", "beacon")) {
				for (Preset p : all) {
					if (p.id().equals(id) && meets(p, hardware)) return p;
				}
			}
		}
		// Weakest first: the last raster preset up to this category is the strongest of it.
		for (int i = all.size() - 1; i >= 0; i--) {
			Preset p = all.get(i);
			if (p.category() <= pick.category() && p.needs().isEmpty()) return p;
		}
		return all.getFirst();
	}

	private static boolean meets(Preset p, Hardware hardware) {
		return (!p.needs().contains(Preset.RAY_QUERY) || hardware.rayQuery())
			&& (!p.needs().contains(Preset.PATH_TRACING_MEMORY) || hardware.vramBytes() >= PATH_TRACING_BYTES);
	}

	/** Compared for the window the preset was applied for, so resizing is not a change. */
	private static boolean matches(Preset preset, Hardware hardware) {
		int width = hardware.width();
		int height = hardware.height();
		if (Settings.presetWindow != null && Settings.presetWindow.matches("[0-9]{1,5}x[0-9]{1,5}")) {
			String[] size = Settings.presetWindow.split("x");
			width = Integer.parseInt(size[0]);
			height = Integer.parseInt(size[1]);
		}
		Properties now = Settings.values();
		return PresetValues.of(preset, width, height).entrySet().stream().allMatch(e -> e.getValue().equals(now.get(e.getKey())));
	}

	/** A preset's game options as this machine takes them: a longer render distance than it offers is cut to that. */
	public static Properties gameValues(Preset preset) {
		Properties values = new Properties();
		values.putAll(preset.vanilla());
		values.setProperty("renderDistance", Integer.toString(renderDistance(preset)));
		return values;
	}

	public static int renderDistance(Preset preset) {
		return Math.min(Integer.parseInt(preset.vanilla().get("renderDistance")), game.maxRenderDistance());
	}

	private static boolean gameMatches(Preset preset) {
		return gameValues(preset).equals(game.read());
	}

	private static void write(Preset pick, Preset applied, Hardware hardware) {
		Settings.readOwned(PresetValues.of(applied, hardware.width(), hardware.height()));
		Settings.preset = pick.id();
		Settings.presetWindow = hardware.width() + "x" + hardware.height();
		Settings.save();
	}

	/** Keeps the player's own values for undo. Going from one untouched preset to another keeps the older snapshot. */
	private static void remember(List<Preset> all, Hardware hardware) {
		State state = state(all, hardware);
		if (state != null && !state.custom() && Files.exists(snapshotFile())) return;
		Properties now = Settings.values();
		Properties before = new Properties();
		PresetValues.of(all.getFirst()).stringPropertyNames().forEach(key -> before.setProperty(key, now.getProperty(key)));
		Properties theirs = game.read();
		theirs.stringPropertyNames().forEach(key -> before.setProperty(GAME + key, theirs.getProperty(key)));
		if (Settings.preset != null) before.setProperty("preset", Settings.preset);
		if (Settings.presetWindow != null) before.setProperty("preset_window", Settings.presetWindow);
		Settings.write(snapshotFile(), before, "Candela settings from before a preset.");
	}
}
