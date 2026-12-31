package dev.candela.mixin;

import dev.candela.distant.FarStore;
import dev.candela.distant.WorldGenerator;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@Inject(method = "prepareLevels", at = @At("TAIL"))
	private void candela$newWorld(CallbackInfo ci) {
		if ((Object) this instanceof IntegratedServer server) {
			FarStore.open(server.getWorldPath(LevelResource.ROOT).resolve("candela").resolve("distant"));
			WorldGenerator.newWorld(server);
		}
	}
}
