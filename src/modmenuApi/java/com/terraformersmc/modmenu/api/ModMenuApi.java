package com.terraformersmc.modmenu.api;

/** Only the signature Candela implements, so it compiles without Mod Menu. Not part of the jar. */
public interface ModMenuApi {
	default ConfigScreenFactory<?> getModConfigScreenFactory() {
		return screen -> null;
	}
}
