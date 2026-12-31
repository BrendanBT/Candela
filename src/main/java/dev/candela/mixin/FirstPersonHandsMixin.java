package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.candela.render.HeldFlame;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class FirstPersonHandsMixin {
	@WrapOperation(method = "submitArmWithItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"))
	private void candela$flame(ItemStackRenderState item, PoseStack pose, SubmitNodeCollector collector, int light, int overlay,
			int outline, Operation<Void> submit, @Local(argsOnly = true) ItemStack stack,
			@Local(argsOnly = true) InteractionHand hand, @Local(argsOnly = true) PlayerRenderState player) {
		boolean left = (hand == InteractionHand.OFF_HAND) ^ (player.avatarRenderState.mainArm == HumanoidArm.LEFT);
		boolean lit = HeldFlame.lit(stack);
		submit.call(item, pose, collector, lit ? HeldFlame.BRIGHT : light, overlay, outline);
		if (lit) HeldFlame.submit(pose, collector, stack, left, player.isEyeInWater);
	}
}
