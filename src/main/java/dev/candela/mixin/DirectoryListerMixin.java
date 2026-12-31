package dev.candela.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.renderer.texture.atlas.sources.DirectoryLister;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps material textures out of the game's own atlas, where they would only waste video memory. */
@Mixin(DirectoryLister.class)
abstract class DirectoryListerMixin {
	@ModifyExpressionValue(
		method = "run",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/resources/FileToIdConverter;listMatchingResources(Lnet/minecraft/server/packs/resources/ResourceManager;)Ljava/util/Map;")
	)
	private Map<Identifier, Resource> candela$skipMaterials(Map<Identifier, Resource> files) {
		Map<Identifier, Resource> sprites = new HashMap<>(files);
		sprites.keySet().removeIf(id -> (id.getPath().endsWith("_n.png") || id.getPath().endsWith("_s.png"))
			&& files.containsKey(id.withPath(path -> path.substring(0, path.length() - 6) + ".png")));
		return sprites;
	}
}
