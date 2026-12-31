package dev.candela.weather;

import dev.candela.Candela;
import dev.candela.weather.wind.SwayBinding;

/**
 * Adds the sway call to a terrain vertex shader as it is loaded, so that Minecraft's shader is not
 * copied into the mod. Every variant that reuses the vertex shader (material, water) gets the same source.
 */
public final class ShaderPatch {
	/** For tests, read each time shaders load: leaves the source unchanged. */
	public static final String UNPATCHED_PROPERTY = "candela.swayUnpatched";
	private static final String VANILLA = "minecraft:shaders/core/terrain.vsh";

	private ShaderPatch() {
	}

	public static String load(String file, String source) {
		if (!file.equals(VANILLA) || Boolean.getBoolean(UNPATCHED_PROPERTY) || !SwayBinding.ready()) return source;
		// The sway code reads these, so without them it would not compile.
		if (!source.contains("VertexData decodeVertex(") || !source.contains("TerrainVertexBuffer") || !source.contains("BufferStartOffsets")) {
			Candela.LOGGER.warn("Sway is off for {}: its vertex inputs have changed", file);
			return source;
		}
		return patch(file, source, "pos");
	}

	/**
	 * Inserts the include before {@code main} and the call before the line that projects {@code variable}. Both lines
	 * must occur exactly once, otherwise the source comes back unchanged.
	 */
	public static String patch(String file, String source, String variable) {
		String[] lines = source.split("\n", -1);
		int main = -1;
		int position = -1;
		int mains = 0;
		int positions = 0;
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].strip();
			if (line.startsWith("void main(")) {
				main = i;
				mains++;
			} else if (line.startsWith("gl_Position =") && line.contains("vec4(" + variable + ", 1.0)")) {
				position = i;
				positions++;
			}
		}
		if (mains != 1 || positions != 1 || position < main) {
			Candela.LOGGER.warn("Sway is off for {}: expected one main and one projection of {}, found {} and {}", file, variable, mains, positions);
			return source;
		}
		StringBuilder patched = new StringBuilder(source.length() + 128);
		for (int i = 0; i < lines.length; i++) {
			if (i == main) patched.append("#include <candela:sway.glsl>\n");
			if (i == position) patched.append("    ").append(variable).append(" += candela_sway(").append(variable).append(");\n");
			patched.append(lines[i]);
			if (i < lines.length - 1) patched.append('\n');
		}
		Candela.LOGGER.info("Sway patched into {}", file);
		return patched.toString();
	}
}
