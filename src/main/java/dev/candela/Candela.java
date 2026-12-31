package dev.candela;

import dev.candela.preset.PresetApplier;
import dev.candela.preset.PresetLoader;
import dev.candela.distant.ChunkWatcher;
import dev.candela.distant.FarStore;
import dev.candela.distant.FarTerrain;
import dev.candela.distant.WorldGenerator;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import com.mojang.blaze3d.platform.InputConstants;
import dev.candela.gpu.GpuCapabilities;
import dev.candela.render.LightingRenderer;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.cave.CaveWatch;
import dev.candela.weather.local.LocalWind;
import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Candela implements ClientModInitializer {
	public static final String ID = "candela";
	public static final Logger LOGGER = LoggerFactory.getLogger("Candela");

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}

	@Override
	public void onInitializeClient() {
		DecidedFeed.register();
		Settings.load();
		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			LOGGER.info("{}", GpuCapabilities.detect());
			if (Settings.preset != null) PresetApplier.fit(PresetLoader.load(), PresetApplier.Hardware.current());
			if (GpuCapabilities.vulkanDevice() != null) Health.ready();
		});
		ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> LightingRenderer.chunkChanged(chunk.getPos().x(), chunk.getPos().z()));

		KeyMapping cycleGi = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.candela.cycle_gi", InputConstants.KEY_J, KeyMapping.Category.MISC));
		KeyMapping togglePbr = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.candela.toggle_pbr", InputConstants.KEY_K, KeyMapping.Category.MISC));
		KeyMapping cycleDistant = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.candela.cycle_distant", InputConstants.KEY_H, KeyMapping.Category.MISC));
		dev.candela.debug.WeatherDebug.register();
		registerDistantTerrain();
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (cycleGi.consumeClick()) {
				if (Feature.GI.overriddenBy() != null) {
					if (client.player != null) {
						client.player.sendOverlayMessage(Component.translatable("candela.options.overridden",
							Component.translatable("candela.options." + Feature.GI.overriddenBy().key())));
					}
					continue;
				}
				Feature.GI.set(Feature.GI.levels().get((Feature.GI.level() + 1) % Feature.GI.levels().size()));
				Settings.save();
				if (client.player != null) {
					client.player.sendOverlayMessage(Component.translatable("candela.gi", SettingsScreen.name(Feature.GI.get())));
				}
			}
			ChunkWatcher.tick(client.level);
			LocalWeather.tick(client.level, client.player);
			DecidedFeed.tick(client.level, client.player);
			dev.candela.render.water.SeaState.tick(client.level, client.player);
			AtmosphereFeed.tick(client.level, client.player);
			LocalWind.tick(client.level, client.player == null ? null : client.player.getEyePosition());
			CaveWatch.tick(client.level, client.player == null ? null : client.player.getEyePosition());
			dev.candela.weather.falls.Falls.tick(client.level, client.player == null ? null : client.player.getEyePosition());
			while (cycleDistant.consumeClick()) {
				Settings.nextDistant();
				Settings.save();
				if (client.player != null) {
					int chunks = Settings.distantChunks();
					client.player.sendOverlayMessage(Component.translatable("candela.distant",
						chunks == 0 ? Component.translatable("options.off") : Component.translatable("options.chunks", chunks)));
				}
			}
			while (togglePbr.consumeClick()) {
				Settings.pbr = !Settings.pbr();
				Settings.save();
				if (client.player != null) {
					client.player.sendOverlayMessage(Component.translatable("candela.pbr", Component.translatable(Settings.pbr ? "options.on" : "options.off")));
				}
			}
		});
	}

	private static void registerDistantTerrain() {
		WorldGenerator.register();
		ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> ChunkWatcher.loaded(level, chunk.getPos()));
		ClientChunkEvents.CHUNK_UNLOAD.register(ChunkWatcher::unloaded);
		// Singleplayer worlds keep their distant land in the save folder. See MinecraftServerMixin.
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (server instanceof IntegratedServer integrated) {
				WorldGenerator.tick(integrated);
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			WorldGenerator.reset();
			FarStore.close();
		});
		ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> {
			if (!client.hasSingleplayerServer()) {
				ServerData server = client.getCurrentServer();
				FarStore.open(server == null ? null : FabricLoader.getInstance().getGameDir().resolve("candela").resolve("distant")
					.resolve(UUID.nameUUIDFromBytes(server.ip.getBytes(StandardCharsets.UTF_8)).toString()));
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> {
			if (!client.hasSingleplayerServer()) {
				FarStore.close();
			}
			// Saving is up to the store. This only frees what the client holds, and belongs on the render thread.
			client.execute(() -> {
				ChunkWatcher.clear();
				FarTerrain.clear();
				LocalWeather.clear();
			});
		});
		ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
			if (screen instanceof LevelLoadingScreen) {
				Button play = Button.builder(Component.translatable("candela.world.play"), button -> {
					WorldGenerator.Progress progress = WorldGenerator.progress();
					if (progress != null) {
						progress.stop = true;
					}
				}).bounds(width / 2 - 75, height - 26, 150, 20).build();
				play.setVisible(false);
				Screens.getWidgets(screen).add(play);
				ScreenEvents.afterTick(screen).register(ticked -> play.setVisible(WorldGenerator.progress() != null));
			}
		});
	}
}
