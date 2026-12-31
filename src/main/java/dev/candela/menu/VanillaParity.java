package dev.candela.menu;

import com.google.common.collect.ImmutableList;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.UnsupportedGraphicsWarningScreen;
import net.minecraft.client.renderer.GpuWarnlistManager;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** What the game's video settings screen does around its controls, copied so ours behaves the same. */
public final class VanillaParity {
	private final Minecraft minecraft = Minecraft.getInstance();
	private final Options options = minecraft.options;
	private final GpuWarnlistManager warnings = minecraft.getGpuWarnlistManager();
	private final int mipmaps = options.mipmapLevels().get();
	private final int anisotropy = options.maxAnisotropyBit().get();
	private final TextureFilteringMethod filtering = options.textureFiltering().get();

	public VanillaParity() {
		warnings.resetWarnings();
	}

	/** The game builds this control in its screen, not in Options. */
	static OptionInstance<Integer> resolution(Options options) {
		Window window = Minecraft.getInstance().getWindow();
		Monitor monitor = window.findBestMonitor();
		int current = -1;
		if (monitor != null) {
			Optional<VideoMode> preferred = window.getPreferredFullscreenVideoMode();
			current = preferred.map(monitor::indexOfMode).orElse(-1);
		}
		return new OptionInstance<>("options.fullscreen.exclusive.mode",
			OptionInstance.cachedConstantTooltip(Component.translatable("options.fullscreen.exclusive.mode.tooltip")),
			(caption, index) -> {
				if (monitor == null) return Component.translatable("options.fullscreen.unavailable");
				if (index == -1) return Options.genericValueLabel(caption, Component.translatable("options.fullscreen.current"));
				VideoMode mode = Objects.requireNonNull(monitor.mode(index));
				return Options.genericValueLabel(caption, Component.translatable("options.fullscreen.entry",
					mode.getWidth(), mode.getHeight(), mode.refreshRateLabel(), mode.getRedBits() + mode.getGreenBits() + mode.getBlueBits()));
			},
			new OptionInstance.IntRange(-1, monitor != null ? monitor.modeCount() - 1 : -1), current,
			index -> {
				if (monitor != null) window.setPreferredFullscreenVideoMode(index == -1 ? Optional.empty() : Optional.of(monitor.mode(index)));
			});
	}

	/** Ctrl and the wheel change the GUI scale. */
	@SuppressWarnings("unchecked")
	public boolean scrollGuiScale(OptionsList list, double amount) {
		if (!minecraft.hasControlDown() || !(options.guiScale().values() instanceof OptionInstance.ClampingLazyMaxIntRange range)) return false;
		int current = options.guiScale().get();
		int next = (current == 0 ? range.maxInclusive() + 1 : current) + (int) Math.signum(amount);
		if (next == 0 || next > range.maxInclusive() || next < range.minInclusive()) return false;
		var widget = list.findOption(options.guiScale());
		options.guiScale().set(next);
		if (widget != null) ((CycleButton<Integer>) widget).setValue(next);
		list.setScrollAmount(0);
		return true;
	}

	/** After a click: the graphics card warning, if the click asked for it. */
	public void warnAfterClick(Screen screen, OptionsList list) {
		if (!warnings.isShowingWarning()) return;
		List<Component> text = new ArrayList<>(List.of(Component.translatable("options.graphics.warning.message",
			Component.translatable("options.improvedTransparency"), Component.translatable("options.videoTitle")), CommonComponents.NEW_LINE));
		add(text, "options.graphics.warning.renderer", warnings.getRendererWarnings());
		add(text, "options.graphics.warning.vendor", warnings.getVendorWarnings());
		add(text, "options.graphics.warning.version", warnings.getVersionWarnings());
		minecraft.gui.setScreen(new UnsupportedGraphicsWarningScreen(Component.translatable("options.graphics.warning.title").withStyle(ChatFormatting.RED), text,
			ImmutableList.of(
				new UnsupportedGraphicsWarningScreen.ButtonOption(Component.translatable("options.graphics.warning.accept"), button -> {
					options.improvedTransparency().set(true);
					minecraft.levelExtractor.allChanged();
					warnings.dismissWarning();
					minecraft.gui.setScreen(screen);
				}),
				new UnsupportedGraphicsWarningScreen.ButtonOption(Component.translatable("options.graphics.warning.cancel"), button -> {
					warnings.dismissWarning();
					options.improvedTransparency().set(false);
					@SuppressWarnings("unchecked")
					CycleButton<Boolean> widget = (CycleButton<Boolean>) list.findOption(options.improvedTransparency());
					if (widget != null) widget.setValue(false);
					minecraft.gui.setScreen(screen);
				}))) { });
	}

	private static void add(List<Component> text, String key, String warning) {
		if (warning == null) return;
		text.add(CommonComponents.NEW_LINE);
		text.add(Component.translatable(key, warning).withStyle(ChatFormatting.GRAY));
	}

	/** Mipmaps and filtering need the textures loaded again, once the player leaves. */
	public void reloadTextures() {
		if (options.mipmapLevels().get() == mipmaps && options.maxAnisotropyBit().get() == anisotropy && options.textureFiltering().get() == filtering) return;
		minecraft.updateMaxMipLevel(options.mipmapLevels().get());
		minecraft.delayTextureReload();
	}
}
