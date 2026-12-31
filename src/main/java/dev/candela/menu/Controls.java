package dev.candela.menu;

import com.mojang.serialization.Codec;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Candela's own settings as the game's kind of control. Names are keys under candela.options. */
final class Controls {
	static OptionInstance<Boolean> toggle(String name, boolean value, Consumer<Boolean> change) {
		return OptionInstance.createBoolean("candela.options." + name, tooltip(name), value, change::accept);
	}

	static <T> OptionInstance<T> choice(String name, List<T> values, T value, Codec<T> codec, Function<T, Component> label, Consumer<T> change) {
		return new OptionInstance<>("candela.options." + name, tooltip(name), (caption, current) -> label.apply(current),
			new OptionInstance.Enum<>(values, codec), value, change::accept);
	}

	static OptionInstance<Integer> slider(String name, int from, int to, int value, IntFunction<Component> label, IntConsumer change) {
		return new OptionInstance<>("candela.options." + name, tooltip(name), (caption, current) -> Options.genericValueLabel(caption, label.apply(current)),
			new OptionInstance.IntRange(from, to), Math.clamp(value, from, to), change::accept);
	}

	/** A slider that moves in steps of a percentage, with Off at zero. */
	static OptionInstance<Integer> percent(String name, int steps, int step, int value, IntConsumer change) {
		return slider(name, 0, steps, value / step, at -> at == 0 ? CommonComponents.OPTION_OFF : Component.literal(at * step + "%"),
			at -> change.accept(at * step));
	}

	static <T> OptionInstance.TooltipSupplier<T> tooltip(String name) {
		return OptionInstance.cachedConstantTooltip(Component.translatable("candela.options." + name + ".tooltip"));
	}

	static Component header(String name) {
		return Component.translatable("candela.options.header." + name).withStyle(ChatFormatting.UNDERLINE, ChatFormatting.BOLD);
	}
}
