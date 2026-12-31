package dev.candela.distant.span;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;

/** What a span is made of. A span ends where this changes. */
public enum Material {
	STONE, EARTH, GRASS, SAND, SNOW, LEAVES, LOG, WATER, ICE, GLASS, LIT;

	static final Material[] VALUES = values();

	private static final Map<BlockState, Material> KNOWN = new ConcurrentHashMap<>();

	static Material of(BlockState state) {
		Material known = KNOWN.get(state);
		if (known == null) {
			// Tags arrive with the world, so nothing is asked before one is open.
			known = classify(state);
			KNOWN.put(state, known);
		}
		return known;
	}

	private static Material classify(BlockState state) {
		if (state.getFluidState().is(FluidTags.WATER) && (state.liquid() || !state.isSolidRender())) {
			return WATER;
		}
		if (state.is(BlockTags.LEAVES)) {
			return LEAVES;
		}
		if (state.is(BlockTags.LOGS)) {
			return LOG;
		}
		if (state.getLightEmission() > 7) {
			return LIT;
		}
		if (state.is(BlockTags.ICE)) {
			return ICE;
		}
		if (state.is(BlockTags.SAND)) {
			return SAND;
		}
		if (state.is(BlockTags.SNOW)) {
			return SNOW;
		}
		MapColor map = state.getBlock().defaultMapColor();
		if (map == MapColor.GRASS || map == MapColor.PODZOL) {
			return GRASS;
		}
		if (state.is(BlockTags.DIRT)) {
			return EARTH;
		}
		return state.getBlock() instanceof TransparentBlock ? GLASS : STONE;
	}
}
