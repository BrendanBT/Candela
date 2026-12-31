package dev.candela.weather.cave;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads cells of the loaded world into a grid. Client thread only; never asks for a chunk. */
final class CaveReader {
	private static final byte UNSEEN = 0, AIR = 1, SOLID = 2, WATER = 3;
	private static final int SIDE = CaveGrid.CELL;

	/** All cells, nearest to the middle of the grid first. */
	static final int[] ORDER = order();

	private static final byte LAVA = 4, HEAT = 8, PLANT = 12, ICE = 16, KIND = 3, SOURCE = 28;

	final BiomeTable biomes = new BiomeTable();
	private byte[] kinds = new byte[0];

	/** Counted, not compared: it is made within a tick's budget. */
	private static int[] order() {
		int[] start = new int[far(0) + 2], order = new int[CaveGrid.CELLS];
		for (int c = 0; c < order.length; c++) start[far(c) + 1]++;
		for (int d = 1; d < start.length; d++) start[d] += start[d - 1];
		for (int c = 0; c < order.length; c++) order[start[far(c)]++] = c;
		return order;
	}

	private static int far(int cell) {
		int x = cell % CaveGrid.SX - CaveGrid.SX / 2, z = cell / CaveGrid.SX % CaveGrid.SZ - CaveGrid.SZ / 2;
		int y = cell / (CaveGrid.SX * CaveGrid.SZ) - CaveGrid.SY / 2;
		return x * x + y * y + z * z;
	}

	/** What stops air: full blocks but leaves, stairs, slabs, glass panes, lava, and shut doors and trapdoors. */
	private byte kind(BlockState state) {
		int id = Block.getId(state);
		if (id >= kinds.length) kinds = Arrays.copyOf(kinds, Math.max(id + 1, Block.BLOCK_STATE_REGISTRY.size()));
		byte kind = kinds[id];
		if (kind != UNSEEN) return kind;
		Block block = state.getBlock();
		boolean solid;
		if (block instanceof DoorBlock || block instanceof TrapDoorBlock) {
			solid = !state.getValue(BlockStateProperties.OPEN);
		} else {
			solid = block instanceof StairBlock || block instanceof SlabBlock || state.getFluidState().is(FluidTags.LAVA)
				|| BuiltInRegistries.BLOCK.getKey(block).getPath().endsWith("glass_pane")
				|| !(block instanceof LeavesBlock) && state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		}
		kind = state.getFluidState().is(FluidTags.WATER) ? WATER : solid ? SOLID : AIR;
		int source = state.getFluidState().is(FluidTags.LAVA) ? LAVA : burns(state) ? HEAT
			: state.is(BlockTags.ICE) || state.is(BlockTags.SNOW) ? ICE
			: block instanceof LeavesBlock || block instanceof VegetationBlock || block instanceof VineBlock
				|| BuiltInRegistries.BLOCK.getKey(block).getPath().startsWith("moss") ? PLANT : 0;
		return kinds[id] = (byte) (kind | source);
	}

	private static boolean burns(BlockState state) {
		Block block = state.getBlock();
		if (block instanceof BaseFireBlock) return true;
		return (block instanceof CampfireBlock || block instanceof AbstractFurnaceBlock) && state.getValue(BlockStateProperties.LIT);
	}

	/** Reads one cell; true if the grid changed. */
	boolean read(Level level, CaveGrid grid, int cell) {
		int x0 = grid.originX + cell % CaveGrid.SX * SIDE, z0 = grid.originZ + cell / CaveGrid.SX % CaveGrid.SZ * SIDE;
		int y0 = grid.originY + cell / (CaveGrid.SX * CaveGrid.SZ) * SIDE;
		if (!(level.getChunkSource().getChunk(x0 >> 4, z0 >> 4, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) {
			return grid.forget(cell);
		}
		// The origin is a multiple of 16, so a cell lies in one section.
		if (y0 + SIDE - 1 > level.getMaxY()) return grid.set(cell, -1L, -1L, 0);
		if (y0 < level.getMinY()) return grid.set(cell, 0, 0, 0);
		LevelChunkSection section = chunk.getSection(chunk.getSectionIndex(y0));
		long air = 0, sky = 0;
		int water = 0;
		int[] found = new int[5];
		if (section.hasOnlyAir()) {
			air = -1L;
		} else if (section.maybeHas(state -> kind(state) != SOLID)) {
			for (int b = 0; b < 64; b++) {
				byte kind = kind(section.getBlockState((x0 + (b & 3)) & 15, (y0 + (b >> 4)) & 15, (z0 + (b >> 2 & 3)) & 15));
				if ((kind & KIND) == AIR) air |= 1L << b;
				else if ((kind & KIND) == WATER) water++;
				found[(kind & SOURCE) >> 2]++;
			}
		}
		int above = 0;
		if (air != 0) {
			for (int column = 0; column < 16; column++) {
				int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (x0 + (column & 3)) & 15, (z0 + (column >> 2)) & 15);
				if (column == 5) above = Math.max(0, top - y0 - 2);
				for (int y = Math.max(top + 1 - y0, 0); y < SIDE; y++) sky |= 1L << (column + 16 * y);
			}
		}
		boolean differs = grid.set(cell, air, sky, water);
		short biome = biomes.id(chunk.getBiome(x0 + 2, y0 + 2, z0 + 2));
		return grid.setSources(cell, found[1], found[2], found[3], found[4], biome, above) | differs;
	}
}
