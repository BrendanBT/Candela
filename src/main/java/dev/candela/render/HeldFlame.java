package dev.candela.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.candela.Feature;
import dev.candela.Settings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Vector3f;

/** Small emissive billboards in the first-person pass, following equip, swing and view bob. */
public final class HeldFlame {
	public static final int BRIGHT = 0x00F000F0;
	private static final Identifier FLAME = Identifier.withDefaultNamespace("textures/particle/flame.png");
	private static final Identifier SOUL = Identifier.withDefaultNamespace("textures/particle/soul_fire_flame.png");
	private static final Identifier COPPER = Identifier.withDefaultNamespace("textures/particle/copper_fire_flame.png");
	private static final Identifier PIXEL = Identifier.withDefaultNamespace("textures/particle/generic_0.png");

	public static boolean lit(ItemStack stack) {
		return Settings.enabled && Settings.heldStrength > 0
			&& (Feature.TORCH_LIGHTS.on() || Feature.RT_LIGHTS.on() || Feature.PT_LIGHTS.on() || Feature.PATH_TRACING.on())
			&& (stack.is(Items.TORCH) || stack.is(Items.COPPER_TORCH) || stack.is(Items.SOUL_TORCH) || stack.is(Items.REDSTONE_TORCH));
	}

	public static void submit(PoseStack pose, SubmitNodeCollector collector, ItemStack stack, boolean left, boolean submerged) {
		var client = Minecraft.getInstance();
		float time = (client.level.getGameTime() % 81920 + client.getDeltaTracker().getGameTimeDeltaPartialTick(false)) * 0.05F;
		Identifier flame = stack.is(Items.COPPER_TORCH) ? COPPER : stack.is(Items.SOUL_TORCH) ? SOUL : FLAME;
		int tint = flame == COPPER ? 0x32ff95 : flame == SOUL ? 0x38eaff : stack.is(Items.REDSTONE_TORCH) ? 0xff2816 : 0xff901c;
		int tier = Settings.sparks && !submerged ? Feature.PARTICLES.level() : 0;
		int count = (tier * 3 + (tier > 0 ? 1 : 0)) * Settings.particleDensity / 100;
		// Generated first-person model: translation (1.13, 3.2, 1.13), scale .68, tip at row 6.
		Vector3f p = pose.last().pose().transformPosition(left ? -0.070625F : 0.070625F, 0.277F, 0.0347F, new Vector3f());
		if (!stack.is(Items.REDSTONE_TORCH) && !submerged) {
			collector.order(2).submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(flame), (transform, vertices) -> {
				float height = 0.063F + 0.005F * (float) Math.sin(time * 19);
				for (int i = 0; i < 4; i++) {
					float u = i == 1 || i == 2 ? 1 : 0, v = i < 2 ? 1 : 0;
					vertices.addVertex(p.x + (2*u - 1) * 0.061F, p.y + 0.046F + (1 - 2*v) * height, p.z + 0.019F,
						-1, u, v, OverlayTexture.NO_OVERLAY, BRIGHT, 0, 0, 1);
				}
			});
		}
		collector.order(1).submitCustomGeometry(pose, RenderTypes.entityTranslucentEmissive(PIXEL), (transform, vertices) -> {
			float pulse = 0.94F + 0.06F * (float) Math.sin(time * 19.0);
			float z = p.z + 0.007F;
			// A radial falloff around the wick. Duplicate the centre to form triangles in a quad batch.
			float radius = 0.092F * pulse;
			float x0 = radius, y0 = 0;
			for (int i = 1; i <= 12; i++) {
				float x1 = radius * (float) Math.cos(i * Math.PI / 6);
				float y1 = radius * (float) Math.sin(i * Math.PI / 6);
				vertex(vertices, p.x, p.y, z, tint | 0x88000000);
				vertex(vertices, p.x + x0, p.y + y0, z, tint);
				vertex(vertices, p.x + x1, p.y + y1, z, tint);
				vertex(vertices, p.x, p.y, z, tint | 0x88000000);
				x0 = x1;
				y0 = y1;
			}
			quad(vertices, p.x, p.y, z, 0.015F, 0.015F, tint, 0.65F);
			for (int i = 0; i < count; i++) {
				float age = (time * (1.0F + (i % 3) * 0.25F) + i * 0.618F) % 1;
				boolean smoke = tier >= 3 && i % 4 == 3;
				float size = smoke ? 0.008F + age * 0.02F : 0.005F * (1.0F - 0.65F * age);
				float x = p.x + (0.01F + age * 0.035F) * (float) Math.sin(5 * age + 17 * i);
				quad(vertices, x, p.y + 0.018F + 0.21F * age, z, size, size, smoke ? 0x58595b : tint, (1 - age) * (smoke ? 0.38F : 0.94F));
			}
		});
	}

	private static void quad(VertexConsumer out, float x, float y, float z, float w, float h, int tint, float alpha) {
		int argb = ((int) (255 * alpha) << 24) | tint;
		for (int i = 0; i < 4; i++) {
			vertex(out, x + (i == 1 || i == 2 ? w : -w), y + (i < 2 ? -h : h), z, argb);
		}
	}

	private static void vertex(VertexConsumer out, float x, float y, float z, int argb) {
		out.addVertex(x, y, z, argb, 0.5625F, 0.5625F, OverlayTexture.NO_OVERLAY, BRIGHT, 0, 0, 1);
	}
}
