package dev.candela.distant;

import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.ChunkInput;
import dev.candela.distant.span.ChunkSpans;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.jspecify.annotations.Nullable;

/**
 * Reads a saved chunk through the game's own IO worker: no ticket, nothing loaded into the world and nothing marked to
 * be saved. A chunk that was never saved creates no file.
 */
final class SavedChunkReader {
	private SavedChunkReader() {
	}

	/** Null if the world has no finished chunk there. */
	static CompletableFuture<@Nullable ChunkData> read(ServerLevel level, ChunkPos pos) {
		return level.getChunkSource().chunkMap.read(pos)
			.thenApplyAsync(tag -> tag.map(found -> spans(level, found)).orElse(null), Util.backgroundExecutor());
	}

	private static @Nullable ChunkData spans(ServerLevel level, CompoundTag tag) {
		int current = SharedConstants.getCurrentVersion().dataVersion().version();
		if (NbtUtils.getDataVersion(tag, -1) < current) {
			// Upgraded in memory only, as the game does before it loads a chunk.
			tag = level.getChunkSource().chunkMap.upgradeChunkTag(tag, -1,
				ChunkMap.getChunkDataFixContextTag(level.dimension(), java.util.Optional.empty()), current);
		}
		SerializableChunkData data = SerializableChunkData.parse(level, level.palettedContainerFactory(), tag);
		if (data == null || data.chunkStatus() != ChunkStatus.FULL) {
			return null;
		}
		LevelChunkSection[] sections = new LevelChunkSection[level.getSectionsCount()];
		DataLayer[] sky = new DataLayer[sections.length];
		DataLayer[] block = new DataLayer[sections.length];
		for (SerializableChunkData.SectionData section : data.sectionData()) {
			int index = level.getSectionIndexFromSectionY(section.y());
			if (index >= 0 && index < sections.length) {
				sections[index] = section.chunkSection();
				sky[index] = section.skyLight();
				block[index] = section.blockLight();
			}
		}
		for (int i = 0; i < sections.length; i++) {
			if (sections[i] == null) {
				sections[i] = new LevelChunkSection(level.palettedContainerFactory());
			}
		}
		int min = level.getMinY();
		ChunkInput.Light light = (x, y, z) -> {
			int index = y - min >> 4;
			return (sky[index] == null ? 0 : sky[index].get(x, y - min & 15, z) << 4)
				| (block[index] == null ? 0 : block[index].get(x, y - min & 15, z));
		};
		return ChunkSpans.of(new ChunkInput(data.chunkPos().x(), data.chunkPos().z(), sections, min, light));
	}
}
