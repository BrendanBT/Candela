package dev.candela.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import dev.candela.Candela;
import java.util.Map;
import net.minecraft.client.gui.GuiPipeline;

/** Reuse the vanilla GUI vertex layout, blend and depth state. Only neutral GUI texels change. */
public final class GreyTheme extends RenderPipeline {
	public static final GuiPipeline TEXTURED = GuiPipeline.of(() -> new GreyTheme(GuiPipeline.TEXTURED.pipeline(), false));
	public static final GuiPipeline CONTAINER = GuiPipeline.of(() -> new GreyTheme(GuiPipeline.TEXTURED.pipeline(), true));

	private GreyTheme(RenderPipeline gui, boolean container) {
		super(Candela.id(container ? "pipeline/grey_container" : "pipeline/grey"), Map.of(ShaderType.VERTEX, gui.getShaders().get(ShaderType.VERTEX),
			ShaderType.FRAGMENT, Candela.id(container ? "core/grey_container" : "core/grey")), gui.getShaderDefines(), gui.getBindGroupLayouts(),
			gui.getColorTargetStates().toArray(ColorTargetState[]::new), gui.getDepthStencilState(), gui.getPolygonMode(),
			gui.isCull(), gui.getVertexFormatBindings().toArray(VertexFormat[]::new), gui.getPrimitiveTopology(), gui.pushConstantSize());
	}

	public static boolean panel(String path) {
		return path.equals("textures/atlas/gui.png") || path.startsWith("textures/gui/") && !path.startsWith("textures/gui/title/") && !path.startsWith("textures/gui/preset/");
	}

	public static int fill(int argb) {
		int grey = argb & 255;
		if (grey < 100 || grey > 235 || (argb & 0xffffff) != grey * 0x010101) return argb;
		return (argb & 0xff000000) | (grey * 2 / 5) * 0x010101;
	}
}
