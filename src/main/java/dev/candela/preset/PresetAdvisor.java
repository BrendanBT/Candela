package dev.candela.preset;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.renderpearl.api.device.DeviceType;
import dev.candela.Candela;
import dev.candela.Upscaling;
import dev.candela.gpu.GpuCapabilities;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;

/** Says which preset suits a machine, from the rules in presets/hardware.json. Applies nothing. */
public final class PresetAdvisor {
	/** The preset's id and a text key saying why. */
	public record Suggestion(String preset, String reason) {
	}

	private static final int VENDOR_APPLE = 0x106B;
	private static final int DRIVER_MOLTENVK = 14;

	private PresetAdvisor() {
	}

	/** For the running machine. Null only if nothing can be read. */
	public static @Nullable Suggestion suggest() {
		try {
			GpuCapabilities gpu = GpuCapabilities.detect();
			GpuCapabilities.Identity id = GpuCapabilities.identity();
			var window = Minecraft.getInstance().getWindow();
			Suggestion suggestion = suggest(gpu.name(), GpuCapabilities.deviceType(), id.vendor(), id.driver(), gpu.vramBytes(),
				gpu.rayTracing(), window.getWidth(), window.getHeight());
			Candela.LOGGER.info("Preset advisor: name '{}', type {}, vendor 0x{}, device 0x{}, driver {}, heap {} MiB, ray query {}, window {}x{} -> {} ({})",
				gpu.name(), GpuCapabilities.deviceType(), Integer.toHexString(id.vendor()), Integer.toHexString(id.device()), id.driver(),
				gpu.vramBytes() >> 20, gpu.rayTracing(), window.getWidth(), window.getHeight(), suggestion.preset(), suggestion.reason());
			return suggestion;
		} catch (RuntimeException e) {
			Candela.LOGGER.warn("Could not read the hardware for a preset suggestion", e);
			return null;
		}
	}

	/** The same from plain values. Ids of 0 and a heap of 0 mean unread; a window of 0 is not judged. */
	public static Suggestion suggest(String name, DeviceType type, int vendor, int driver, long heapBytes, boolean rayQuery,
			int width, int height) {
		JsonObject rules = rules();
		List<Preset> all = PresetLoader.load();
		String raw = name.toLowerCase(Locale.ROOT);
		String model = model(raw);
		String preset;
		String reason;
		JsonObject handheld = rules.getAsJsonObject("handheld");
		if (driver == DRIVER_MOLTENVK && raw.startsWith("apple") || vendor == VENDOR_APPLE) {
			String hit = firstWords(rules, "mac", model);
			preset = hit != null ? hit : firstWords(rules, "mac", "apple");
			reason = "mac";
		} else if (handheld.getAsJsonArray("match").asList().stream().anyMatch(match -> raw.contains(match.getAsString()))) {
			preset = handheld.get("preset").getAsString();
			reason = "handheld";
		} else if (type == DeviceType.INTEGRATED) {
			// Shared memory says nothing about speed, so it is never looked at here.
			preset = firstWords(rules, "integrated", model);
			reason = preset != null ? "integrated" : "unknown";
			if (preset == null) preset = rules.get("unknown").getAsString();
		} else if (type == DeviceType.DISCRETE) {
			preset = card(rules, model);
			reason = preset != null ? "card" : "memory";
			if (preset == null) preset = byMemory(rules, heapBytes);
			if (raw.contains("laptop") || raw.contains("max-q") || raw.contains("mobile")) {
				preset = smaller(rules, preset);
				reason = "laptop";
			}
			JsonObject small = rules.getAsJsonObject("small_memory");
			if (heapBytes > 0 && heapBytes < small.get("under_gib").getAsLong() << 30
					&& find(all, preset).category() > find(all, small.get("preset").getAsString()).category()) {
				preset = small.get("preset").getAsString();
			}
		} else {
			preset = rules.get(type == DeviceType.CPU ? "cpu" : "unknown").getAsString();
			reason = "unknown";
		}

		PresetApplier.Hardware hardware = new PresetApplier.Hardware(rayQuery, heapBytes, width, height);
		preset = PresetApplier.usable(find(all, preset), all, hardware).id();
		while (tooLarge(find(all, preset), width, height) && !smaller(rules, preset).equals(preset)) {
			preset = PresetApplier.usable(find(all, smaller(rules, preset)), all, hardware).id();
			reason = "screen";
		}
		return new Suggestion(preset, "candela.preset.reason." + reason);
	}

	/** True when even two upscaling steps down, all the screen rule may move, still draws over 1.3 times what the preset was made for. */
	private static boolean tooLarge(Preset p, int width, int height) {
		Upscaling lowest = Upscaling.values()[Math.min(p.upscaling().ordinal() + 2, Upscaling.ULTRA_PERFORMANCE.ordinal())];
		double scale = lowest.scale / (double) p.upscaling().scale;
		return (double) width * height * scale * scale / ((double) p.width() * p.height()) > 1.3;
	}

	/** "NVIDIA GeForce RTX 3060 Laptop GPU" becomes "rtx 3060". */
	static String model(String name) {
		return name.toLowerCase(Locale.ROOT)
			.replaceAll("\\((r|tm)\\)", "")
			.replaceAll("\\([^)]*\\)?", " ")
			.replaceAll("\\b\\d+ ?gi?b\\b", " ")
			.replaceAll("with max-q design|max-q", " ")
			.replaceAll("\\b(nvidia|geforce|amd|ati|intel|radeon|graphics|series|gpu|laptop|mobile)\\b", " ")
			.trim().replaceAll("\\s+", " ");
	}

	private static @Nullable String firstWords(JsonObject rules, String list, String model) {
		for (JsonElement element : rules.getAsJsonArray(list)) {
			JsonObject rule = element.getAsJsonObject();
			for (JsonElement match : rule.getAsJsonArray("match")) {
				if ((" " + model + " ").contains(" " + match.getAsString() + " ")) return rule.get("preset").getAsString();
			}
		}
		return null;
	}

	private static @Nullable String card(JsonObject rules, String model) {
		for (var row : rules.getAsJsonObject("cards").entrySet()) {
			for (JsonElement card : row.getValue().getAsJsonArray()) {
				if (card.getAsString().equals(model)) return row.getKey();
			}
		}
		return null;
	}

	private static String byMemory(JsonObject rules, long heapBytes) {
		for (JsonElement element : rules.getAsJsonArray("unknown_card_by_memory")) {
			JsonObject rule = element.getAsJsonObject();
			if (heapBytes < rule.get("under_gib").getAsLong() << 30) return rule.get("preset").getAsString();
		}
		return rules.get("unknown").getAsString();
	}

	/** The preset itself when there is nothing below it. */
	private static String smaller(JsonObject rules, String preset) {
		JsonElement below = rules.getAsJsonObject("smaller").get(preset);
		return below == null ? preset : below.getAsString();
	}

	private static Preset find(List<Preset> all, String id) {
		return all.stream().filter(p -> p.id().equals(id)).findFirst()
			.orElseThrow(() -> new IllegalStateException("hardware.json names no preset " + id));
	}

	public static JsonObject rules() {
		try (Reader reader = new InputStreamReader(PresetAdvisor.class.getResourceAsStream("/assets/candela/presets/hardware.json"),
				StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(reader).getAsJsonObject();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
