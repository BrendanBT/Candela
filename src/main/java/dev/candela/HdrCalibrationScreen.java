package dev.candela;

import dev.candela.render.CalibrationPreview;
import dev.candela.render.HdrOutput;
import java.util.Locale;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Edits stay local until Done. The HDR output pass draws the pattern in display nits. */
public final class HdrCalibrationScreen extends Screen implements CalibrationPreview.Source {
	private static final Identifier CREEPER_CHARGE = Identifier.withDefaultNamespace("textures/entity/shield/creeper.png");
	private final Screen parent;
	private final IntConsumer setPeak;
	private int peak = Settings.peakNits;
	private int shadows = Settings.shadowLevel;
	private boolean dark;

	HdrCalibrationScreen(Screen parent, IntConsumer setPeak) {
		super(Component.translatable("candela.calibration.title"));
		this.parent = parent;
		this.setPeak = setPeak;
	}

	@Override
	public CalibrationPreview calibrationPreview() {
		var window = minecraft.getWindow();
		int w = window.getWidth(), h = window.getHeight(), side = CalibrationPreview.side(w, h);
		// The peak step tells the display 10000 nits, so that it does not tone map the square by the value under test.
		return new CalibrationPreview(Settings.paperWhite, peak, Settings.uiNits, shadows,
			dark ? CalibrationPreview.BLACK : CalibrationPreview.PEAK, (w - side) / 2, (h - side) / 2, side, dark ? peak : 10000);
	}

	/** Half the pattern square in GUI units, rounded up so that widgets stay clear of it. */
	private int radius() {
		var window = minecraft.getWindow();
		return (int) Math.ceil(CalibrationPreview.side(window.getWidth(), window.getHeight()) / (2.0 * window.getGuiScale()));
	}

	/** The tabs sit above the square, or as high as the text under them allows. */
	private int tabTop() {
		return Math.max(12, height / 2 - radius() - 56);
	}

	@Override
	protected void init() {
		int x = width / 2, bottom = height / 2 + radius(), buttons = Math.min(bottom + 46, height - 22);
		tab(false, x - 144, tabTop());
		tab(true, x + 2, tabTop());
		var slider = addRenderableWidget(new LevelSlider(x - 118, bottom + 12));
		addRenderableWidget(Button.builder(Component.literal("−"), b -> slider.step(-1)).bounds(x - 144, bottom + 12, 22, 20).build());
		addRenderableWidget(Button.builder(Component.literal("+"), b -> slider.step(1)).bounds(x + 122, bottom + 12, 22, 20).build());
		addRenderableWidget(Button.builder(Component.translatable("candela.calibration.reset"), b -> {
			if (dark) shadows = 40;
			else peak = 1000;
			rebuildWidgets();
		}).bounds(x - 144, buttons, 92, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).bounds(x - 46, buttons, 92, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> {
			setPeak.accept(peak);
			Settings.shadowLevel = shadows;
			Settings.save();
			onClose();
		}).bounds(x + 52, buttons, 92, 20).build());
	}

	private void tab(boolean night, int x, int y) {
		Component label = Component.translatable(night ? "candela.calibration.dark" : "candela.calibration.bright");
		addRenderableWidget(Button.builder(label, b -> {
			dark = night;
			rebuildWidgets();
		}).bounds(x, y, 142, 20).build()).active = dark != night;
	}

	@Override
	public void tick() {
		if (!HdrOutput.active() || !HdrOutput.requested()) onClose();
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
		// The surround of the patterns is 0 nits.
		graphics.fill(0, 0, width, height, 0xFF000000);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		int x = width / 2, tabs = tabTop();
		graphics.centeredText(font, title, x, Math.max(1, tabs - 18), 0xFFFFFFFF);
		int selected = x + (dark ? 2 : -144);
		graphics.fill(selected, tabs + 20, selected + 142, tabs + 22, 0xFF81D7FF);
		String key = dark ? "candela.calibration.dark" : "candela.calibration.bright";
		graphics.centeredText(font, Component.translatable(key + ".guide"), x, tabs + 28, 0xFFECEFF4);
		graphics.centeredText(font, Component.translatable(key + ".hint"), x, tabs + 40, 0xFFB8C4D1);
		// The game's Creeper Charge is the mask. The HDR pass assigns the luminances, while normal screenshots
		// retain a visible SDR preview. The square is drawn inside the pass's own, never past it.
		var pattern = calibrationPreview();
		double scale = minecraft.getWindow().getGuiScale();
		int left = (int) Math.ceil(pattern.x() / scale), top = (int) Math.ceil(pattern.y() / scale);
		int right = (int) ((pattern.x() + pattern.side()) / scale), bottom = (int) ((pattern.y() + pattern.side()) / scale);
		graphics.fill(left, top, right, bottom, dark ? 0xFF000000 : 0xFFCCCCCC);
		int cx = (left + right) / 2, cy = (top + bottom) / 2, side = right - left;
		if (dark) {
			creeper(graphics, cx - side / 4, cy, side / 15 * 3, 0xFF161616);
			creeper(graphics, cx + side / 4, cy, side / 15 * 3, 0xFF161616);
		} else {
			creeper(graphics, cx, cy, side / 12 * 3, 0xFFFFFFFF);
		}
		super.extractRenderState(graphics);
	}

	private static void creeper(GuiGraphicsExtractor graphics, int x, int y, int half, int tint) {
		graphics.blit(GuiPipeline.TEXTURED, CREEPER_CHARGE, x - half, y - half, 4, 10, half * 2, half * 2, 6, 6, 64, 64, tint);
	}

	private final class LevelSlider extends AbstractSliderButton {
		LevelSlider(int x, int y) {
			super(x, y, 236, 20, Component.empty(), dark ? shadows / 80.0 : (peak - 400) / 3600.0);
			updateMessage();
		}

		void step(int direction) {
			setValue(dark ? (shadows + direction) / 80.0 : (peak - 400 + direction * 25) / 3600.0);
		}

		@Override
		protected void applyValue() {
			if (dark) shadows = (int) Math.round(value * 80);
			else peak = 400 + 25 * (int) Math.round(value * 144);
		}

		@Override
		protected void updateMessage() {
			setMessage(dark
				? Component.translatable("candela.calibration.shadows", String.format(Locale.ROOT, "%+.1f", (shadows - 40) / 10.0))
				: Component.translatable("candela.calibration.peak", peak));
		}
	}
}
