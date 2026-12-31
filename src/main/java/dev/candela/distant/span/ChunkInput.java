package dev.candela.distant.span;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;

/**
 * The blocks of one chunk, from a loaded chunk or a saved one. Also lets the game's own tint code read biome colours
 * from it.
 */
public final class ChunkInput implements BlockAndTintGetter {
	/** Sky and block light of a block, as sky * 16 + block. */
	public interface Light {
		int at(int x, int y, int z);
	}

	private final LevelChunkSection[] sections;
	private final int minY;
	private final Light light;
	public final int chunkX;
	public final int chunkZ;

	public ChunkInput(int chunkX, int chunkZ, LevelChunkSection[] sections, int minY, Light light) {
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.sections = sections;
		this.minY = minY;
		this.light = light;
	}

	/** x and z within the chunk, y in the world. */
	BlockState state(int x, int y, int z) {
		int section = y - this.minY >> 4;
		if (section < 0 || section >= this.sections.length || this.sections[section].hasOnlyAir()) {
			return Blocks.AIR.defaultBlockState();
		}
		return this.sections[section].getBlockState(x, y - this.minY & 15, z);
	}

	boolean emptySection(int y) {
		return this.sections[y - this.minY >> 4].hasOnlyAir();
	}

	int light(int x, int y, int z) {
		return this.light.at(x, y, z);
	}

	/** One above the highest block of the highest section that holds any. */
	int ceiling() {
		for (int i = this.sections.length - 1; i >= 0; i--) {
			if (!this.sections[i].hasOnlyAir()) {
				return this.minY + (i + 1) * 16;
			}
		}
		return this.minY;
	}

	@Override
	public int getBlockTint(BlockPos pos, ColorResolver resolver) {
		int section = Math.clamp(pos.getY() - this.minY >> 4, 0, this.sections.length - 1);
		return resolver.getColor(this.sections[section].getBiome((pos.getX() & 15) >> 2, (pos.getY() - this.minY & 15) >> 2,
			(pos.getZ() & 15) >> 2).value(), pos.getX(), pos.getZ());
	}

	@Override
	public CardinalLighting cardinalLighting() {
		return CardinalLighting.DEFAULT;
	}

	@Override
	public LevelLightEngine getLightEngine() {
		return LevelLightEngine.EMPTY;
	}

	@Override
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		return this.state(pos.getX() & 15, pos.getY(), pos.getZ() & 15);
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return this.getBlockState(pos).getFluidState();
	}

	@Override
	public int getHeight() {
		return this.sections.length * 16;
	}

	@Override
	public int getMinY() {
		return this.minY;
	}
}
