package dev.candela;

import dev.candela.menu.Effect;
import dev.candela.menu.Menu;
import dev.candela.menu.PreviewPanel;
import dev.candela.menu.Tab;
import dev.candela.menu.TabList;
import dev.candela.menu.VanillaParity;
import dev.candela.render.HdrOutput;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;
import org.jspecify.annotations.Nullable;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * Candela's menu: its own settings and the game's video options, in tabs. The pages are in dev.candela.menu.
 * Opens from the options menu, the video settings and Mod Menu. Changes apply at once.
 */
public final class SettingsScreen extends OptionsSubScreen {
	private static final int HEADER_HEIGHT = 46;
	/** From this width the preview panel stands beside the list, below it under this. */
	private static final int SIDE_BY_SIDE = 420;
	private static final int ROWS = 320;

	private final VanillaParity vanilla = new VanillaParity();
	private final Map<Tab, Button> tabs = new EnumMap<>(Tab.class);
	private Tab tab = Tab.PRESETS;
	private Menu menu;
	private PreviewPanel preview;
	private @Nullable Effect effect;
	private StringWidget restartWarning;
	private boolean built;
	private boolean hdrAvailable;
	/** Set while a screen of our own is over the menu, which the player has not left then. */
	private boolean calibrating;

	public SettingsScreen(Screen lastScreen) {
		super(lastScreen, Minecraft.getInstance().options, Component.translatable("candela.options.title"));
	}

	public static Button openButton(Screen from, int width) {
		return Button.builder(Component.translatable("candela.options.open"), button -> Minecraft.getInstance().gui.setScreen(new SettingsScreen(from))).width(width).build();
	}

	/** A tab's button: its first page, also when it is the open tab. */
	public void show(Tab next) {
		open(next, null);
	}

	/** One effect of the Quality tab, or with null the list of them. */
	public void show(@Nullable Effect next) {
		open(Tab.QUALITY, next);
	}

	public @Nullable Effect effect() {
		return effect;
	}

	private void open(Tab nextTab, @Nullable Effect nextEffect) {
		list.applyUnsavedChanges();
		tab = nextTab;
		effect = nextEffect;
		fill();
		list.setScrollAmount(0);
	}

	/** Builds the rows of the open tab again, after something changed which rows there are or what they show. */
	public void refill() {
		list.applyUnsavedChanges();
		double scroll = list.scrollAmount();
		fill();
		list.setScrollAmount(scroll);
	}

	// Header, list and footer are made once. The game's screen adds them again each time it is rebuilt, which would
	// leave old lists and buttons under the new ones.
	@Override
	protected void addTitle() {
		if (built) return;
		layout.setHeaderHeight(HEADER_HEIGHT);
		LinearLayout header = LinearLayout.vertical().spacing(2);
		header.defaultCellSetting().alignHorizontallyCenter();
		header.addChild(new StringWidget(title, font));
		LinearLayout row = header.addChild(LinearLayout.horizontal().spacing(2));
		for (Tab each : Tab.values()) {
			tabs.put(each, row.addChild(Button.builder(each.title(), button -> show(each)).width(76).build()));
		}
		// Its room is always there, so the rows do not jump when the warning appears.
		restartWarning = header.addChild(new StringWidget(300, 9, CommonComponents.EMPTY, font));
		layout.addToHeader(header);
	}

	@Override
	protected void addContents() {
		if (!built) {
			list = layout.addToContents(new TabList(minecraft, width, this));
			preview = layout.addToContents(new PreviewPanel((TabList) list, font));
		}
		addOptions();
	}

	@Override
	protected void addFooter() {
		if (built) return;
		built = true;
		layout.addToFooter(Button.builder(CommonComponents.GUI_DONE, button -> onClose()).width(200).build());
	}

	@Override
	protected void addOptions() {
		fill();
	}

	private void fill() {
		TabList rows = (TabList) list;
		rows.reset();
		hdrAvailable = HdrOutput.available();
		tabs.forEach((each, button) -> button.setMessage(each == tab
			? each.title().copy().withStyle(ChatFormatting.YELLOW, ChatFormatting.UNDERLINE) : each.title()));
		menu = new Menu(this, rows);
		tab.add(menu);
		menu.refresh();
	}

	@Override
	protected void repositionElements() {
		super.repositionElements();
		int top = layout.getHeaderHeight();
		int room = height - top - layout.getFooterHeight();
		if (width >= SIDE_BY_SIDE) {
			int panel = Math.min(width - ROWS - 4, 180);
			int rows = width - panel - 4;
			list.updateSizeAndPosition(rows, room, 0, top);
			preview.setRectangle(panel - 6, room - 4, rows + 8, top + 2);
		} else {
			list.updateSizeAndPosition(width, room - 48, 0, top);
			preview.setRectangle(Math.min(width - 8, 310), 46, (width - Math.min(width - 8, 310)) / 2, top + room - 47);
		}
	}

	@Override
	public void tick() {
		super.tick();
		if (hdrAvailable != HdrOutput.available()) refill();
		restartWarning.setMessage(options.isRestartRequiredToApplyVideoSettings()
			? Component.translatable("options.restartRequired").withColor(0xFFDF5050) : CommonComponents.EMPTY);
		menu.refresh();
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		if (!super.mouseClicked(event, doubled)) return false;
		vanilla.warnAfterClick(this, list);
		return true;
	}

	@Override
	public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
		return vanilla.scrollGuiScale(list, vertical) || super.mouseScrolled(x, y, horizontal, vertical);
	}

	@Override
	public void onClose() {
		minecraft.getWindow().changeFullscreenVideoMode();
		super.onClose();
	}

	@Override
	public void removed() {
		if (!calibrating) vanilla.reloadTextures();
		calibrating = false;
		super.removed();
		Settings.save();
	}

	public void calibrate(IntConsumer peakNits) {
		list.applyUnsavedChanges();
		calibrating = true;
		minecraft.gui.setScreen(new HdrCalibrationScreen(this, peakNits));
	}

	/** What the rows are centred on. */
	public int rowsWidth() {
		return list.getWidth();
	}

	public Font getFont() {
		return font;
	}

	public static Component name(Quality quality) {
		return quality == Quality.OFF ? CommonComponents.OPTION_OFF : Component.translatable("candela.quality." + quality.name().toLowerCase(Locale.ROOT));
	}
}
