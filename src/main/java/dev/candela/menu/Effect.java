package dev.candela.menu;

import dev.candela.rt.RayTracer;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;

/** The Quality tab, one short group per effect. */
public enum Effect {
	SHADOWS(LightRows::shadows),
	SHADE(LightRows::shade),
	LIGHT(LightRows::light),
	RAYS(LightRows::rays),
	WATER(SkyRows::water),
	CLOUDS(SkyRows::clouds),
	WEATHER(SkyRows::weather),
	MIST(SkyRows::mist),
	PARTICLES(SkyRows::particles),
	MATERIALS(LightRows::materials),
	LENS(LightRows::lens),
	DISTANCE(WorldRows::distance),
	TEXTURES(WorldRows::textures),
	UPSCALING(WorldRows::upscaling);

	private final Consumer<Menu> rows;

	Effect(Consumer<Menu> rows) {
		this.rows = rows;
	}

	public boolean available() {
		return this != RAYS || RayTracer.supported();
	}

	public Component title() {
		return Component.translatable("candela.menu.effect." + name().toLowerCase(Locale.ROOT));
	}

	void add(Menu menu) {
		this.rows.accept(menu);
	}
}
