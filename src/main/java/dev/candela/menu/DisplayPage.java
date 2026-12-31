package dev.candela.menu;

import dev.candela.FrameMode;
import dev.candela.gpu.GpuCapabilities;
import com.mojang.blaze3d.platform.MacosUtil;
import com.mojang.serialization.Codec;
import dev.candela.Settings;
import dev.candela.render.FrameGeneration;
import dev.candela.render.LowLatency;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

/** Screen, frame rate and picture output. */
final class DisplayPage {
	static void add(Menu menu) {
		var options = menu.options;
		menu.header("screen");
		menu.small(options.fullscreen(), options.exclusiveFullscreen());
		menu.big(VanillaParity.resolution(options));
		menu.small(options.guiScale(), options.fov());
		menu.big(options.gamma());

		menu.header("frames");
		menu.small(options.enableVsync(), options.framerateLimit());
		addFrameTarget(menu);
		menu.big(Controls.toggle("frame_flow", Settings.frameFlow, value -> Settings.frameFlow = value));
		if (GpuCapabilities.vulkanDevice() != null) addLatency(menu);
		if (FrameGeneration.supported()) addFrameGeneration(menu);
		menu.big(options.inactivityFpsLimit());

		HdrRows.add(menu);

		menu.header("system");
		menu.big(options.preferredGraphicsBackend());
		menu.note(options.preferredGraphicsBackend(), "backend.tooltip");
		if (Util.getPlatform() == Util.OS.WINDOWS) menu.big(options.preferDXGIPresent());
		if (MacosUtil.IS_MACOS) menu.big(options.macFullscreenMenuVisibility());
		menu.big(Controls.choice("ui_theme", List.of(false, true), Settings.darkUi, Codec.BOOL,
			dark -> Component.translatable(dark ? "candela.theme.dark" : "candela.theme.light"), dark -> Settings.darkUi = dark));
	}

	private static void addLatency(Menu menu) {
		List<Settings.Latency> modes = LowLatency.boostSupported() ? List.of(Settings.Latency.values()) : List.of(Settings.Latency.OFF, Settings.Latency.ON);
		menu.big(Controls.choice("low_latency", modes, modes.contains(Settings.lowLatency) ? Settings.lowLatency : Settings.Latency.ON,
			Codec.INT.xmap(i -> Settings.Latency.values()[i], Settings.Latency::ordinal),
			mode -> Component.translatable("candela.latency." + mode.name().toLowerCase(Locale.ROOT)), mode -> Settings.lowLatency = mode));
	}

	private static void addFrameGeneration(Menu menu) {
		var modes = FrameGeneration.modes();
		var off = FrameMode.OFF;
		menu.big(Controls.choice("frame_generation", modes, modes.contains(Settings.frameGeneration) ? Settings.frameGeneration : off,
			Codec.INT.xmap(i -> FrameMode.values()[i], Enum::ordinal), mode -> switch (mode) {
				case AUTO -> Component.translatable("candela.frames.auto");
				case OFF -> CommonComponents.OPTION_OFF;
				case FSR -> Component.translatable("candela.frames.fsr");
				default -> Component.translatable("candela.frames.dlss", mode.multiplier);
			}, mode -> Settings.frameGeneration = mode));
	}

	private static void addFrameTarget(Menu menu) {
		var font = menu.screen.getFont();
		Component label = Component.translatable("candela.options.target_fps");
		EditBox input = new EditBox(font, 150, 20, label) {
			@Override
			public void insertText(String text) {
				if (text.matches("[0-9]*") && getValue().length() - getHighlighted().length() + text.length() <= 4) {
					super.insertText(text);
				}
			}
		};
		input.setMaxLength(4);
		input.setHint(Component.translatable("candela.options.target_fps.hint"));
		input.setValue(Settings.targetFps == 0 ? "" : Integer.toString(Settings.targetFps));
		input.setTooltip(Tooltip.create(Component.translatable("candela.options.target_fps.tooltip")));
		input.setResponder(text -> {
			int value = text.isEmpty() ? 0 : Integer.parseInt(text);
			boolean valid = value == 0 || value >= 10 && value <= Settings.MAX_FPS;
			input.setTextColor(valid ? EditBox.DEFAULT_TEXT_COLOR : 0xFFFF7777);
			Settings.targetFps = valid ? value : 0;
		});
		menu.list.addSmall(new StringWidget(150, 20, label, font), input);
	}
}
