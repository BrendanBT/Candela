package dev.candela.menu;

import dev.candela.Settings;
import dev.candela.render.HdrOutput;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** HDR output, only on a display that can show it. */
final class HdrRows {
	static void add(Menu menu) {
		if (!HdrOutput.available()) return;
		menu.header("hdr");
		menu.big(Controls.toggle("hdr10", Settings.hdr10, value -> Settings.hdr10 = value));
		var peak = Controls.slider("peak_nits", 16, 160, Settings.peakNits / 25,
			value -> Component.literal(value * 25 + " nits"), value -> Settings.peakNits = value * 25);
		Button calibrate = Button.builder(Component.translatable("candela.options.calibrate"), button -> {
			menu.screen.calibrate(nits -> {
				peak.set(nits / 25);
				menu.screen.resetOption(peak);
			});
		}).width(310).build();
		calibrate.setTooltip(Tooltip.create(Component.translatable("candela.options.calibrate.tooltip")));
		menu.onTick(() -> calibrate.active = HdrOutput.active() && HdrOutput.requested());
		menu.big(calibrate);
		menu.big(peak);
		menu.big(Controls.slider("paper_white", 8, 40, Settings.paperWhite / 10,
			value -> Component.literal(value * 10 + " nits"), value -> Settings.paperWhite = value * 10));
		menu.big(Controls.slider("ui_nits", 4, 40, Settings.uiNits / 10,
			value -> Component.literal(value * 10 + " nits"), value -> Settings.uiNits = value * 10));
	}
}
