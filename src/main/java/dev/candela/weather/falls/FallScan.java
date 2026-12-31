package dev.candela.weather.falls;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;

/**
 * Reads the loaded sections round the player for falling water, a little each tick on the client thread: changed sections
 * first, then a sweep outward that starts again when done. Sections whose palette holds none cost one look.
 */
final class FallScan {
	private static final int RADIUS = 6;
	private static final int[][] RING = ring();

	/** Sections with falling water, by section position. */
	final Map<Long, FallMask> masks = new HashMap<>();
	final LinkedHashSet<Long> dirty = new LinkedHashSet<>();
	/** Set when {@link #masks} differs from what was last grouped. */
	boolean changed;
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private int ringAt, sectionAt, middleX, middleZ;
	/** Whole sweeps finished. */
	int sweeps;

	static boolean falling(FluidState fluid) {
		return fluid.is(FluidTags.WATER) && fluid.isFalling();
	}

	private static boolean fallingBlock(BlockState state) {
		return falling(state.getFluidState());
	}

	void run(ClientLevel level, int chunkX, int chunkZ, long deadline) {
		while (!this.dirty.isEmpty() && System.nanoTime() < deadline) {
			var first = this.dirty.iterator();
			long key = first.next();
			first.remove();
			this.read(level, SectionPos.x(key), SectionPos.y(key), SectionPos.z(key));
		}
		// At most one sweep a tick, however little there is to read.
		int most = RING.length * level.getSectionsCount();
		for (int looked = 0; looked < most && System.nanoTime() < deadline; looked++) {
			if (this.ringAt == 0 && this.sectionAt == 0) {
				this.middleX = chunkX;
				this.middleZ = chunkZ;
			}
			this.read(level, this.middleX + RING[this.ringAt][0], level.getMinSectionY() + this.sectionAt, this.middleZ + RING[this.ringAt][1]);
			if (++this.sectionAt >= level.getSectionsCount()) {
				this.sectionAt = 0;
				if (++this.ringAt >= RING.length) {
					this.ringAt = 0;
					this.sweeps++;
					this.forget(chunkX, chunkZ);
				}
			}
		}
	}

	private void forget(int chunkX, int chunkZ) {
		this.changed |= this.masks.values().removeIf(m -> Math.abs(m.x - chunkX) > RADIUS || Math.abs(m.z - chunkZ) > RADIUS);
	}

	private void read(ClientLevel level, int sx, int sy, int sz) {
		long key = SectionPos.asLong(sx, sy, sz);
		int index = sy - level.getMinSectionY();
		if (index < 0 || index >= level.getSectionsCount()) return;
		FallMask mask = null;
		if (level.getChunkSource().getChunk(sx, sz, ChunkStatus.FULL, false) instanceof LevelChunk chunk) {
			LevelChunkSection section = chunk.getSection(index);
			if (!section.hasOnlyAir() && section.maybeHas(FallScan::fallingBlock)) mask = this.copy(level, section, sx, sy, sz);
		}
		FallMask old = mask == null ? this.masks.remove(key) : this.masks.put(key, mask);
		if (mask == null ? old != null : old == null || !old.sameAs(mask)) this.changed = true;
	}

	private FallMask copy(ClientLevel level, LevelChunkSection section, int sx, int sy, int sz) {
		FallMask mask = new FallMask(sx, sy, sz);
		boolean any = false;
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					if (!fallingBlock(section.getBlockState(x, y, z))) continue;
					any = true;
					FallMask.set(mask.falling, x, y, z);
					BlockState below = y > 0 ? section.getBlockState(x, y - 1, z)
						: level.getBlockState(this.pos.set(sx * 16 + x, sy * 16 - 1, sz * 16 + z));
					FluidState fluid = below.getFluidState();
					if (fluid.is(FluidTags.WATER)) {
						if (!falling(fluid)) FallMask.set(mask.onWater, x, y, z);
					} else if (!below.isAir() && fluid.isEmpty()) {
						FallMask.set(mask.onRock, x, y, z);
					}
				}
			}
		}
		return any ? mask : null;
	}

	/** A block changed: its section, and the one above if it may be the ground under a fall there. */
	void mark(BlockPos at) {
		this.dirty.add(SectionPos.asLong(at.getX() >> 4, at.getY() >> 4, at.getZ() >> 4));
		if ((at.getY() & 15) == 15) this.dirty.add(SectionPos.asLong(at.getX() >> 4, (at.getY() >> 4) + 1, at.getZ() >> 4));
	}

	private static int[][] ring() {
		int side = RADIUS * 2 + 1;
		int[][] out = new int[side * side][];
		for (int i = 0; i < out.length; i++) out[i] = new int[] {i % side - RADIUS, i / side - RADIUS};
		java.util.Arrays.sort(out, java.util.Comparator.comparingInt(c -> c[0] * c[0] + c[1] * c[1]));
		return out;
	}
}
