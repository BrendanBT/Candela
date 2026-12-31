package dev.candela;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceType;
import dev.candela.render.VendorUpscaler;
import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import org.jspecify.annotations.Nullable;

public final class Settings {
	/** The system property lets plain checks use a file of their own, without a game. */
	public static final Path FILE = System.getProperty("candela.config") != null ? Path.of(System.getProperty("candela.config"))
		: FabricLoader.getInstance().getConfigDir().resolve("candela.properties");

	/** The preset the player picked, and the window size it was applied for. Null in a config that never had one. */
	public static @Nullable String preset;
	public static @Nullable String presetWindow;

	public static boolean frameFlow = true;
	public static boolean darkUi = false;
	public static boolean hdr10 = false;
	public static int peakNits = 1000;
	public static int shadowLevel = 40; // 0..80, in tenths of a stop around neutral (40)
	public static int paperWhite = 200;
	public static int uiNits = 160;
	public static boolean hdr = true;
	/** Clouds driven by the local weather; off leaves the game's own. */
	public static volatile boolean localWeather = true;
	public static boolean windSway = true;
	/** The sky worked out from sun and weather, at Extreme weather and clouds only. */
	public static boolean physicalSky = true;
	/** The eyes slowly get used to the dark underground. */
	public static boolean eyeAdaptation = true;
	public static int exposure = 100;
	public static int vignette = 0;
	public static int grain = 0;
	public static int aberration = 0;
	public static int heldStrength = 80;
	public static int shaftStrength = 100;
	public static int shaftRange = 64;
	public static boolean traceShafts = false;
	public static int particleDensity = 100;
	public static boolean bubbles = true;
	public static boolean sediment = true;
	public static boolean dust = true;
	public static boolean sparks = true;
	public static boolean precipitation = true;
	public static boolean particleLight = true;
	/** The particle elements, and whether each is on. A preset never changes them. */
	public static final List<String> ELEMENTS = List.of("fallmist", "spray", "wavemist", "wind", "sand", "snow");
	public static final boolean[] elements = {true, true, true, true, true, true};
	public static volatile boolean enabled = true;
	/** Whether the weather simulation runs; otherwise it is Ultra light. */
	public static boolean simulated() {
		return enabled && localWeather;
	}

	/** Haze and light shafts in percent. 0 is off. */
	public static int volumetrics = 100;
	/** How colourful bounce light is, in percent. 0 is grey. */
	public static int bounceColor = 100;
	/** Draws terrain twice, so it starts off on integrated GPUs. Null until the player or the hardware decides. */
	public static @Nullable Boolean pbr;

	/** Null until the player or the hardware decides. */
	public static @Nullable Upscaling upscaling;
	/** Null picks what suits this graphics card. */
	public static @Nullable UpscaleMethod upscaleMethod;
	/** Lets DLSS clean up path tracing where it can. */
	public static boolean rayReconstruction = true;
	public enum Latency { OFF, ON, BOOST }
	public static Latency lowLatency = Latency.OFF;
	public static FrameMode frameGeneration = FrameMode.AUTO;
	/** Target displayed FPS, including interpolated pictures. Zero keeps manual quality. */
	public static int targetFps;
	public static final int MAX_FPS = 1000;
	/** Sharpening in percent. Null until the player decides: then it only makes up for upscaling. */
	public static @Nullable Integer sharpness;
	/** Glow around bright things in percent. Null until the player decides: then off on integrated GPUs. */
	public static @Nullable Integer bloom;

	/** How far distant land reaches, in chunks. 0 is off. Null until the player or the hardware decides. */
	public static @Nullable Integer distant;
	/** More detail in distant land. Null until the player or the hardware decides. */
	public static @Nullable Boolean fineDistant;
	/** How long a new singleplayer world generates land before the player enters. 0 is off. */
	public static int newWorldSeconds = 300;
	/** How much the far land curves away under the horizon, in percent. 0 is flat. */
	public static int horizon = 100;
	/** Keeps generating land around the player at a low rate. */
	public static boolean backgroundGeneration = true;

	private Settings() {
	}

	public static boolean pbr() {
		if (pbr == null) {
			pbr = RenderSystem.getDevice().getDeviceInfo().type() == DeviceType.DISCRETE;
		}
		return pbr;
	}

	public static Upscaling upscaling() {
		if (upscaling == null) {
			upscaling = RenderSystem.getDevice().getDeviceInfo().type() == DeviceType.DISCRETE ? Upscaling.OFF : Upscaling.QUALITY;
		}
		return upscaling;
	}

	public static UpscaleMethod upscaleMethod() {
		if (upscaleMethod == null) {
			var info = RenderSystem.getDevice().getDeviceInfo();
			String name = (info.name() + " " + info.vendorName()).toLowerCase(Locale.ROOT);
			// The vendors' networks cost integrated graphics more than they gain.
			UpscaleMethod best = info.type() != DeviceType.DISCRETE ? UpscaleMethod.BUILT_IN : name.contains("nvidia") ? UpscaleMethod.DLSS
				: name.contains("amd") || name.contains("radeon") ? UpscaleMethod.FSR : name.contains("intel") ? UpscaleMethod.XESS : UpscaleMethod.BUILT_IN;
			return VendorUpscaler.has(best) ? best : UpscaleMethod.BUILT_IN;
		}
		return VendorUpscaler.has(upscaleMethod) ? upscaleMethod : UpscaleMethod.BUILT_IN;
	}

	public static int sharpness() {
		return sharpness != null ? sharpness : upscaling() == Upscaling.OFF ? 0 : 60;
	}

	public static int bloom() {
		// The strength only; Feature.BLOOM_QUALITY is what starts off on integrated graphics.
		return bloom == null ? 60 : bloom;
	}

	public static int distantChunks() {
		if (distant == null) {
			distant = RenderSystem.getDevice().getDeviceInfo().type() == DeviceType.DISCRETE ? 128 : 64;
		}
		return distant;
	}

	/** Whether distant land close to the render distance shows single blocks. Weak hardware starts at 2x2 blocks. */
	public static boolean fineDistant() {
		if (fineDistant == null) {
			fineDistant = RenderSystem.getDevice().getDeviceInfo().type() == DeviceType.DISCRETE;
		}
		return fineDistant;
	}

	/** Distance in blocks at which distant land goes from 1 to 2 blocks per cell. The next steps follow at each doubling. */
	public static float detailDistance() {
		return fineDistant() ? 256.0F : 128.0F;
	}

	/** Back to what suits this hardware. */
	public static void reset() {
		preset = null;
		presetWindow = null;
		frameFlow = true;
		darkUi = false;
		hdr10 = false;
		peakNits = 1000;
		shadowLevel = 40;
		paperWhite = 200;
		uiNits = 160;
		hdr = true;
		exposure = 100;
		vignette = 0;
		grain = 0;
		aberration = 0;
		heldStrength = 80;
		shaftStrength = 100;
		shaftRange = 64;
		traceShafts = false;
		particleDensity = 100;
		bubbles = true;
		localWeather = true;
		windSway = true;
		physicalSky = true;
		eyeAdaptation = true;
		sediment = true;
		dust = true;
		sparks = true;
		precipitation = true;
		particleLight = true;
		Arrays.fill(elements, true);
		enabled = true;
		for (Feature feature : Feature.values()) {
			feature.set(null);
		}
		volumetrics = 100;
		bounceColor = 100;
		pbr = null;
		upscaling = null;
		sharpness = null;
		bloom = null;
		upscaleMethod = null;
		rayReconstruction = true;
		frameGeneration = FrameMode.AUTO;
		lowLatency = Latency.OFF;
		targetFps = 0;
		distant = null;
		fineDistant = null;
		newWorldSeconds = 300;
		horizon = 100;
		backgroundGeneration = true;
	}

	public static void nextDistant() {
		int now = distantChunks();
		distant = now == 0 ? 32 : now >= 128 ? 0 : now * 2;
	}

	private static int number(Properties file, String key, int fallback, int highest) {
		try {
			return Math.clamp(Integer.parseInt(file.getProperty(key, Integer.toString(fallback)).trim()), 0, highest);
		} catch (NumberFormatException e) {
			Candela.LOGGER.warn("{} in {} is not a number, using {}", key, FILE, fallback);
			return fallback;
		}
	}

	public static void load() {
		Properties file = new Properties();
		if (Files.exists(FILE)) {
			try (Reader reader = Files.newBufferedReader(FILE)) {
				file.load(reader);
			} catch (IOException | IllegalArgumentException e) {
				Candela.LOGGER.warn("Could not read {}, using defaults", FILE, e);
			}
		}
		frameFlow = Boolean.parseBoolean(file.getProperty("frame_flow", "true"));
		darkUi = Boolean.parseBoolean(file.getProperty("dark_ui", "false"));
		hdr10 = Boolean.parseBoolean(file.getProperty("hdr10", "false"));
		peakNits = Math.max(400, number(file, "peak_nits", 1000, 4000));
		shadowLevel = number(file, "hdr_shadow_level", 40, 80);
		paperWhite = Math.max(80, number(file, "paper_white", 200, 400));
		uiNits = Math.max(40, number(file, "ui_nits", 160, 400));
		hdr = true;
		exposure = Math.max(5, number(file, "exposure", 100, 200));
		vignette = number(file, "vignette", 0, 100);
		grain = number(file, "grain", 0, 100);
		aberration = number(file, "aberration", 0, 100);
		heldStrength = number(file, "held_strength", 80, 150);
		shaftStrength = number(file, "shaft_strength", 100, 200);
		eyeAdaptation = Boolean.parseBoolean(file.getProperty("eye_adaptation", "true"));
		enabled = Boolean.parseBoolean(file.getProperty("enabled", "true"));
		bounceColor = number(file, "bounce_color", 100, 200);
		try {
			lowLatency = Latency.valueOf(file.getProperty("low_latency", "off").trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException ignored) {
			lowLatency = Latency.OFF;
		}
		targetFps = number(file, "target_fps", 0, MAX_FPS);
		if (targetFps < 10) {
			targetFps = 0;
		}
		newWorldSeconds = number(file, "new_world_seconds", 300, 3600);
		horizon = number(file, "curved_horizon", 100, 100);
		preset = file.getProperty("preset");
		presetWindow = file.getProperty("preset_window");
		for (int i = 0; i < elements.length; i++) {
			elements[i] = Boolean.parseBoolean(file.getProperty("particle_" + ELEMENTS.get(i), "true"));
		}
		readOwned(file);
	}

	/** The settings a preset owns, and only those. A missing key goes back to automatic or its default. */
	public static void readOwned(Properties file) {
		shaftRange = number(file, "shaft_range", 64, 96);
		traceShafts = Boolean.parseBoolean(file.getProperty("trace_shafts", "false"));
		particleDensity = number(file, "particle_density", 100, 200);
		bubbles = Boolean.parseBoolean(file.getProperty("bubbles", "true"));
		localWeather = Boolean.parseBoolean(file.getProperty("local_weather", "true"));
		windSway = Boolean.parseBoolean(file.getProperty("wind_sway", "true"));
		physicalSky = Boolean.parseBoolean(file.getProperty("physical_sky", "true"));
		sediment = Boolean.parseBoolean(file.getProperty("sediment", "true"));
		dust = Boolean.parseBoolean(file.getProperty("dust", "true"));
		sparks = Boolean.parseBoolean(file.getProperty("sparks", "true"));
		precipitation = Boolean.parseBoolean(file.getProperty("precipitation", "true"));
		particleLight = Boolean.parseBoolean(file.getProperty("particle_light", "true"));
		for (Feature feature : Feature.values()) {
			feature.load(file);
		}
		volumetrics = number(file, "volumetrics", 100, 150);
		String materials = file.getProperty("pbr", "auto");
		pbr = materials.equals("auto") ? null : Boolean.valueOf(materials);
		upscaling = null;
		for (Upscaling mode : Upscaling.values()) {
			if (mode.name().equalsIgnoreCase(file.getProperty("upscaling", "auto").trim())) {
				upscaling = mode;
			}
		}
		upscaleMethod = null;
		for (UpscaleMethod method : UpscaleMethod.values()) {
			if (method.name().equalsIgnoreCase(file.getProperty("upscaler", "auto").trim())) {
				upscaleMethod = method;
			}
		}
		frameGeneration = FrameMode.parse(file.getProperty("frame_generation", "auto"));
		rayReconstruction = Boolean.parseBoolean(file.getProperty("ray_reconstruction", "true"));
		sharpness = file.getProperty("sharpness", "auto").equals("auto") ? null : (Integer) number(file, "sharpness", 60, 100);
		bloom = file.getProperty("bloom", "auto").equals("auto") ? null : (Integer) number(file, "bloom", 60, 200);
		distant = file.getProperty("distant_chunks", "auto").equals("auto") ? null : (Integer) number(file, "distant_chunks", 64, 128);
		String detail = file.getProperty("distant_detail", "auto");
		fineDistant = detail.equals("auto") ? null : (Boolean) detail.equals("high");
		backgroundGeneration = Boolean.parseBoolean(file.getProperty("background_generation", "true"));
	}

	/** Everything as it is saved. Automatic values stay "auto": nothing here asks the hardware. */
	public static Properties values() {
		Properties file = new Properties();
		file.setProperty("frame_flow", Boolean.toString(frameFlow));
		file.setProperty("dark_ui", String.valueOf(darkUi));
		file.setProperty("hdr10", String.valueOf(hdr10));
		file.setProperty("peak_nits", String.valueOf(peakNits));
		file.setProperty("hdr_shadow_level", String.valueOf(shadowLevel));
		file.setProperty("paper_white", String.valueOf(paperWhite));
		file.setProperty("ui_nits", String.valueOf(uiNits));
		file.setProperty("exposure", String.valueOf(exposure));
		file.setProperty("vignette", String.valueOf(vignette));
		file.setProperty("grain", String.valueOf(grain));
		file.setProperty("aberration", String.valueOf(aberration));
		file.setProperty("held_strength", String.valueOf(heldStrength));
		file.setProperty("shaft_strength", String.valueOf(shaftStrength));
		file.setProperty("shaft_range", String.valueOf(shaftRange));
		file.setProperty("trace_shafts", String.valueOf(traceShafts));
		file.setProperty("particle_density", String.valueOf(particleDensity));
		file.setProperty("bubbles", String.valueOf(bubbles));
		file.setProperty("local_weather", String.valueOf(localWeather));
		file.setProperty("wind_sway", String.valueOf(windSway));
		file.setProperty("physical_sky", String.valueOf(physicalSky));
		file.setProperty("eye_adaptation", String.valueOf(eyeAdaptation));
		file.setProperty("sediment", String.valueOf(sediment));
		file.setProperty("dust", String.valueOf(dust));
		file.setProperty("sparks", String.valueOf(sparks));
		file.setProperty("precipitation", String.valueOf(precipitation));
		file.setProperty("particle_light", String.valueOf(particleLight));
		for (int i = 0; i < elements.length; i++) {
			file.setProperty("particle_" + ELEMENTS.get(i), String.valueOf(elements[i]));
		}
		file.setProperty("enabled", Boolean.toString(enabled));
		for (Feature feature : Feature.values()) {
			feature.save(file);
		}
		file.setProperty("volumetrics", Integer.toString(volumetrics));
		file.setProperty("bounce_color", Integer.toString(bounceColor));
		file.setProperty("pbr", pbr == null ? "auto" : pbr.toString());
		file.setProperty("upscaling", upscaling == null ? "auto" : upscaling.name().toLowerCase(Locale.ROOT));
		file.setProperty("upscaler", upscaleMethod == null ? "auto" : upscaleMethod.name().toLowerCase(Locale.ROOT));
		file.setProperty("frame_generation", frameGeneration.name().toLowerCase(Locale.ROOT));
		file.setProperty("low_latency", lowLatency.name().toLowerCase(Locale.ROOT));
		file.setProperty("target_fps", Integer.toString(targetFps));
		file.setProperty("ray_reconstruction", Boolean.toString(rayReconstruction));
		file.setProperty("sharpness", sharpness == null ? "auto" : sharpness.toString());
		file.setProperty("bloom", bloom == null ? "auto" : bloom.toString());
		file.setProperty("distant_chunks", distant == null ? "auto" : distant.toString());
		file.setProperty("distant_detail", fineDistant == null ? "auto" : fineDistant ? "high" : "low");
		file.setProperty("new_world_seconds", Integer.toString(newWorldSeconds));
		file.setProperty("curved_horizon", Integer.toString(horizon));
		file.setProperty("background_generation", Boolean.toString(backgroundGeneration));
		if (preset != null) file.setProperty("preset", preset);
		if (presetWindow != null) file.setProperty("preset_window", presetWindow);
		return file;
	}

	public static void save() {
		write(FILE, values(), "Candela. shadows, volumetric_quality and parallax: auto, off, low, medium, high, ultra. ao and gi: up to high. volumetrics: 0-150 percent. pbr: auto, true, false. distant_chunks: auto, 0 (off) to 128. distant_detail: auto, low, high");
	}

	/** Without the date line that Properties adds, so equal settings make equal files. */
	public static void write(Path path, Properties values, String comment) {
		try (Writer writer = Files.newBufferedWriter(path)) {
			StringWriter text = new StringWriter();
			values.store(text, comment);
			text.toString().lines().filter(line -> !line.startsWith("#") || line.startsWith("#" + comment.substring(0, 7)))
				.forEach(line -> {
					try {
						writer.write(line + "\n");
					} catch (IOException e) {
						throw new UncheckedIOException(e);
					}
				});
		} catch (IOException | UncheckedIOException e) {
			Candela.LOGGER.warn("Could not save {}", path, e);
		}
	}
}
