package dev.candela.menu;

import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;

public enum Tab {
	PRESETS(PresetsPage::add),
	DISPLAY(DisplayPage::add),
	QUALITY(QualityPage::add),
	ADVANCED(AdvancedPage::add);

	private final Consumer<Menu> page;

	Tab(Consumer<Menu> page) {
		this.page = page;
	}

	public void add(Menu menu) {
		this.page.accept(menu);
	}

	public Component title() {
		return Component.translatable("candela.menu.tab." + name().toLowerCase(Locale.ROOT));
	}
}
