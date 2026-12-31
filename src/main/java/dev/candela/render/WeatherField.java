package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import dev.candela.Feature;
import java.lang.ref.WeakReference;
import net.minecraft.util.Mth;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** A sliding, world-aligned patch sampled only from loaded chunks. Never request terrain for weather. */
final class WeatherField {
	static final int SIDE = 16;
	private static final int LOCAL = SIDE * SIDE;
	private static final int REGIONAL = 8 * 8;
	static final int VECTORS = LOCAL + REGIONAL + 3;
	/** Roof height marking a cell that still needs probing: unloaded, or newly inside the window. */
	private static final float UNKNOWN = 4096;
	private final float[] cells = new float[(LOCAL + REGIONAL) * 4];
	private final float[] previous = new float[cells.length];
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private WeakReference<ClientLevel> world = new WeakReference<>(null);
	private int x0, z0, regionX, regionZ, detail;
	private long tick;

	void write(Std140Builder out, ClientLevel level, Vec3 eye, boolean overworld, int air) {
		float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		long now = level.getGameTime();
		int quality = air > 0 ? Feature.WEATHER.level() : 0;
		float rain = overworld ? level.getRainLevel(partial) : 0;
		float thunder = overworld ? level.getThunderLevel(partial) : 0;
		int x = Math.floorDiv((int) Math.floor(eye.x), 2) * 2 - SIDE;
		int z = Math.floorDiv((int) Math.floor(eye.z), 2) * 2 - SIDE;
		boolean needed = overworld && quality > 0;
		if (needed && (!world.refersTo(level) || x0 != x || z0 != z || detail != quality || now != tick)) {
			boolean stale = detail != quality || !world.refersTo(level) || now - tick > 8;
			boolean moved = x0 != x || z0 != z;
			int oldX = x0, oldZ = z0, oldRegionX = regionX, oldRegionZ = regionZ;
			if (!world.refersTo(level)) world = new WeakReference<>(level);
			x0 = x;
			z0 = z;
			regionX = Math.floorDiv(x + SIDE, 16) * 16 - 64;
			regionZ = Math.floorDiv(z + SIDE, 16) * 16 - 64;
			detail = quality;
			tick = now;
			if (moved && !stale) {
				System.arraycopy(cells, 0, previous, 0, cells.length);
				shift(0, SIDE, (x0 - oldX) / 2, (z0 - oldZ) / 2);
				shift(LOCAL, 8, (regionX - oldRegionX) / 16, (regionZ - oldRegionZ) / 16);
			}
			sample(level, stale, moved);
		}
		out.putVec4(rain, thunder, quality, (Math.floorMod(now, 81920L) + partial) * 0.05F);
		out.putVec4((float) (eye.x - x), (float) (eye.z - z), level.getSeaLevel(), needed ? 1 : 0);
		out.putVec4((float) (eye.x - regionX), (float) (eye.z - regionZ), morningMist(level.getOverworldClockTime()), 0);
		for (int i = 0; i < cells.length; i += 4) out.putVec4(cells[i], cells[i+1], cells[i+2], cells[i+3]);
	}

	/** Ground mist by the clock: gathers overnight, whole around sunrise, burnt off by 3000. */
	private static float morningMist(long dayTime) {
		float time = Math.floorMod(dayTime, 24000L);
		float amount = time < 12000 ? 1 - Mth.smoothstep(Math.clamp((time - 500) / 2500, 0, 1))
			: Mth.smoothstep(Math.clamp((time - 16000) / 6000, 0, 1));
		return 0.1F + 0.9F * amount;
	}

	/** Moves kept cells of one grid to their new index; cells that entered the window become unknown. */
	private void shift(int base, int side, int dx, int dz) {
		if (dx == 0 && dz == 0) return;
		for (int row = 0; row < side; row++) {
			for (int column = 0; column < side; column++) {
				int offset = (base + row * side + column) * 4;
				int fromX = column + dx, fromZ = row + dz;
				if (fromX >= 0 && fromX < side && fromZ >= 0 && fromZ < side) {
					System.arraycopy(previous, (base + fromZ * side + fromX) * 4, cells, offset, 4);
				} else cells[offset] = UNKNOWN;
			}
		}
	}

	private void sample(ClientLevel level, boolean stale, boolean moved) {
		int count = detail >= 3 ? LOCAL + REGIONAL : LOCAL;
		for (int i = 0; i < count; i++) {
			int x = i < LOCAL ? x0 + 2 * (i % SIDE) + 1 : regionX + 16 * (i % 8) + 8;
			int z = i < LOCAL ? z0 + 2 * (i / SIDE) + 1 : regionZ + 16 * ((i - LOCAL) / 8) + 8;
			int offset = i * 4;
			// Refresh one eighth of the expensive biome probes per tick. The phase follows the world
			// position, not the array index, so a moving window still reaches every cell.
			int phase = i < LOCAL ? (x >> 1) + 3 * (z >> 1) : (x >> 4) + 3 * (z >> 4);
			boolean probe = stale || cells[offset] == UNKNOWN || (phase & 7) == (tick & 7);
			if (probe) {
				var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
				if (chunk == null) {
					cells[offset] = UNKNOWN;
					cells[offset+1] = cells[offset+2] = cells[offset+3] = 0;
					continue;
				}
				int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) + 1;
				boolean water = chunk.getFluidState(pos.set(x, y - 1, z)).is(FluidTags.WATER);
				pos.set(x, y, z);
				Biome.Precipitation type = level.getBiome(pos).value().getPrecipitationAt(pos, level.getSeaLevel());
				// A local cell is 2x2 columns: shelter it at the highest roof of the four.
				if (i < LOCAL) {
					for (int corner = 1; corner < 4; corner++) {
						y = Math.max(y, chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, (x - (corner & 1)) & 15, (z - (corner >> 1)) & 15) + 1);
					}
				}
				cells[offset] = y;
				cells[offset+1] = type == Biome.Precipitation.NONE ? 0 : type == Biome.Precipitation.SNOW ? -1 : 1;
				cells[offset+2] = water ? 1 : 0;
			}
			// The noise is cheap and depends on time: a moved window needs it everywhere at this tick.
			if (detail == 0 || !probe && !moved) continue;
			// Advect the same field across chunk boundaries. Game ticks freeze with the simulation.
			double u = (x - tick * 0.055) / 64.0;
			double v = (z - tick * 0.023) / 64.0;
			double cover = noise(u, v);
			for (int octave = 1; octave < detail; octave++) {
				double scale = 1 << octave;
				cover += (noise(u * scale, v * scale) - 0.5) / scale;
			}
			cells[offset+3] = (float) Math.clamp(cover, 0, 1);
		}
	}

	private static double noise(double u, double v) {
		int x = (int) Math.floor(u), z = (int) Math.floor(v);
		u -= x;
		v -= z;
		u *= u * (3 - 2 * u);
		v *= v * (3 - 2 * v);
		return (hash(x, z) * (1 - u) + hash(x+1, z) * u) * (1 - v)
			+ (hash(x, z+1) * (1 - u) + hash(x+1, z+1) * u) * v;
	}

	private static double hash(int x, int z) {
		int h = x * 0x1f1f1f1f ^ z * 0x7f4a7c15;
		h = (h ^ (h >>> 16)) * 0x45d9f3b;
		return (h >>> 8) / 16777216.0;
	}
}
