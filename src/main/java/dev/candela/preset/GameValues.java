package dev.candela.preset;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/**
 * The video options of the game itself that presets own, by their options.txt names. The values stay in the game's option
 * objects and options.txt; this is only the way to them. Needs no game.
 */
public interface GameValues {
	/** Every owned option with the game's own default, which is what Automatic goes back to. */
	Map<String, String> DEFAULTS = defaults();

	/** The current value of every owned option. */
	Properties read();

	/** Only the keys given are written, and only owned ones. */
	void write(Properties values);

	/** The longest render distance the game offers on this machine. */
	int maxRenderDistance();

	private static Map<String, String> defaults() {
		Map<String, String> values = new LinkedHashMap<>();
		values.put("renderDistance", "12");
		values.put("entityDistanceScaling", "1.0");
		values.put("mipmapLevels", "4");
		values.put("textureFiltering", "none");
		values.put("maxAnisotropyBit", "2");
		values.put("biomeBlendRadius", "2");
		values.put("ao", "true");
		values.put("entityShadows", "true");
		values.put("improvedFog", "true");
		values.put("improvedTransparency", "false");
		values.put("cutoutLeaves", "true");
		values.put("particles", "all");
		values.put("renderClouds", "fancy");
		values.put("cloudRange", "128");
		values.put("weatherRadius", "10");
		return java.util.Collections.unmodifiableMap(values);
	}
}
