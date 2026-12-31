package dev.candela.render.water;

import dev.candela.weather.local.LocalWind;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The water columns of one square window around the camera, read a few at a time on the client thread. A column is open
 * water, roofed water (flat, no waves) or dry. Columns not loaded count as open sea, so that they make no false shore.
 */
final class ShoreSurvey {
	static final int SIDE = 192;
	private static final int DEEPEST = 16, ROOF = 8;

	final int originX, originZ;
	final short[] level = new short[SIDE * SIDE];
	final byte[] depth = new byte[SIDE * SIDE];
	/** 0 where no waves may be, else 1 to 255 for how much open water lies around. */
	final byte[] open = new byte[SIDE * SIDE];
	final int[] tint = new int[SIDE * SIDE];
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private int next;
	private int sea;

	ShoreSurvey(int centreX, int centreZ, int seaLevel) {
		// In steps of a tile of ShoreDistance: its tiles then stand still in the world.
		originX = Math.floorDiv(centreX, 8) * 8 - SIDE / 2;
		originZ = Math.floorDiv(centreZ, 8) * 8 - SIDE / 2;
		sea = seaLevel - 1;
	}

	/** Reads up to {@code count} columns; true when the window is complete. */
	boolean step(ClientLevel world, int count) {
		int end = Math.min(next + count, SIDE * SIDE);
		for (; next < end; next++) column(world, originX + next % SIDE, originZ + next / SIDE, next);
		return next >= SIDE * SIDE;
	}

	private void column(ClientLevel world, int x, int z, int i) {
		if (!world.hasChunk(x >> 4, z >> 4)) {
			set(i, sea, DEEPEST, 255, 0x3F76E4);
			return;
		}
		int top = world.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
		int y = water(world, x, top, z) ? top : water(world, x, top - 1, z) ? top - 1 : ShoreDistance.DRY;
		boolean roofed = false;
		if (y == ShoreDistance.DRY) {
			y = underRoof(world, x, top, z);
			roofed = y != ShoreDistance.DRY;
		}
		if (y == ShoreDistance.DRY) {
			set(i, y, 0, 0, 0);
			return;
		}
		int deep = 1;
		while (deep < DEEPEST && water(world, x, y - deep, z)) deep++;
		int around = roofed ? 0 : 1 + (int) Math.round(Math.clamp(LocalWind.openWater(x, z), 0.0, 1.0) * 254.0);
		set(i, y, deep, around, BiomeColors.getAverageWaterColor(world, pos.set(x, y, z)));
	}

	/** The surface of water below a roof with air between, or dry. */
	private int underRoof(ClientLevel world, int x, int top, int z) {
		boolean air = false;
		for (int y = top - 1; y >= top - ROOF; y--) {
			if (water(world, x, y, z)) return air ? y : ShoreDistance.DRY;
			air = world.getBlockState(pos.set(x, y, z)).isAir();
		}
		return ShoreDistance.DRY;
	}

	private boolean water(ClientLevel world, int x, int y, int z) {
		return world.getFluidState(pos.set(x, y, z)).is(FluidTags.WATER);
	}

	private void set(int i, int y, int deep, int around, int color) {
		level[i] = (short) y;
		depth[i] = (byte) deep;
		open[i] = (byte) around;
		tint[i] = color;
	}
}
