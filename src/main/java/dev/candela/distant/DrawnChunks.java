package dev.candela.distant;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.BitSet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.FrustumIntersection;

/**
 * Whether the game shows a real chunk completely: every section in view that holds part of its visible surface (the top of each
 * column and the walls down to the columns beside it) is compiled. Sections buried in rock are never compiled, so they
 * are not asked for. Under a roof neither is land the game finds hidden: it never compiles that, and distant land drawn
 * in its place would show on the walls of the cave.
 */
final class DrawnChunks {
	enum State {
		NO,
		/** Drawn, but nothing except air. */
		AIR,
		LAND
	}

	/** Blocks change, so the surface is looked at again after about this long. */
	private static final long RESCAN_NANOS = 1_000_000_000L;

	private record Surface(LevelChunk chunk, int[] sections, long scannedAt) {
	}

	private final Long2ObjectOpenHashMap<Surface> surfaces = new Long2ObjectOpenHashMap<>();
	private final int[] heights = new int[256];
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private long now;
	private Vec3 camera = Vec3.ZERO;
	private FrustumIntersection frustum = new FrustumIntersection();
	/** For {@link #report}: chunks drawn at the last update, and the heights of the sections that held the others back. */
	private int drawn;
	private final java.util.TreeMap<Integer, Integer> missing = new java.util.TreeMap<>();
	private int floor;
	/** Under a roof: the sections the game wants to show. */
	private boolean roofed;
	private final LongOpenHashSet wanted = new LongOpenHashSet();

	/** Forgets chunks that have left the square around the camera. */
	void begin(int centerX, int centerZ, int near, Vec3 camera, FrustumIntersection frustum) {
		this.camera = camera;
		this.frustum = frustum;
		this.now = System.nanoTime();
		this.drawn = 0;
		this.missing.clear();
		this.surfaces.values().removeIf(surface -> {
			ChunkPos at = surface.chunk.getPos();
			return Math.max(Math.abs(at.x() - centerX), Math.abs(at.z() - centerZ)) > near;
		});
		this.wanted.clear();
		var level = Minecraft.getInstance().level;
		this.roofed = level != null && level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mth.floor(camera.x), Mth.floor(camera.z))
			> camera.y + 1.0;
		if (this.roofed) {
			for (var section : Minecraft.getInstance().levelRenderer.visibleSections()) this.wanted.add(section.getSectionNode());
		}
	}

	String report() {
		return this.surfaces.size() + " chunks loaded near, " + this.drawn + " drawn, waiting by section " + this.missing;
	}

	void clear() {
		this.surfaces.clear();
	}

	State state(LevelChunk chunk) {
		long key = chunk.getPos().pack();
		Surface surface = this.surfaces.get(key);
		if (surface == null || surface.chunk != chunk || this.now - surface.scannedAt > RESCAN_NANOS) {
			// Spread the rescans out, so they do not all fall into one frame.
			long spread = surface == null ? (key & 31) * (RESCAN_NANOS / 32) : 0L;
			surface = new Surface(chunk, this.scan(chunk), this.now - spread);
			this.surfaces.put(key, surface);
		}
		if (surface.sections.length == 0) {
			return State.AIR;
		}
		int compiled = 0;
		for (int section : surface.sections) {
			int x = chunk.getPos().getMinBlockX();
			int z = chunk.getPos().getMinBlockZ();
			this.pos.set(x + 8, section * 16 + 8, z + 8);
			if (Minecraft.getInstance().levelRenderer.isSectionCompiledAndVisible(this.pos, 0L)) {
				compiled++;
			} else if (this.roofed ? this.wanted.contains(SectionPos.asLong(chunk.getPos().x(), section, chunk.getPos().z())) : this.inView(x, section * 16, z)) {
				this.missing.merge(section, 1, Integer::sum);
				return State.NO;
			}
		}
		// A chunk wholly out of view counts as not drawn: turning round must not find a hole.
		if (compiled == 0 && !this.roofed) {
			return State.NO;
		}
		this.drawn++;
		return State.LAND;
	}

	/** The game only compiles what the camera can see, so nothing else can be asked of it. */
	private boolean inView(int x, int y, int z) {
		float dx = (float) (x - this.camera.x);
		float dy = (float) (y - this.camera.y);
		float dz = (float) (z - this.camera.z);
		return this.frustum.testAab(dx, dy, dz, dx + 16.0F, dy + 16.0F, dz + 16.0F);
	}

	private int[] scan(LevelChunk chunk) {
		for (int i = 0; i < 256; i++) {
			this.heights[i] = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, i & 15, i >> 4);
		}
		int floor = chunk.getMinY();
		this.floor = floor;
		BitSet found = new BitSet();
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				int top = this.heights[z * 16 + x];
				if (top < floor) {
					continue;
				}
				int low = top;
				low = x > 0 ? this.lower(low, x - 1, z) : low;
				low = x < 15 ? this.lower(low, x + 1, z) : low;
				low = z > 0 ? this.lower(low, x, z - 1) : low;
				low = z < 15 ? this.lower(low, x, z + 1) : low;
				found.set((low - floor) >> 4, ((top - floor) >> 4) + 1);
			}
		}
		IntArrayList sections = new IntArrayList();
		for (int i = found.nextSetBit(0); i >= 0; i = found.nextSetBit(i + 1)) {
			if (!chunk.getSection(i).hasOnlyAir()) {
				sections.add((floor >> 4) + i);
			}
		}
		return sections.toIntArray();
	}

	/** A neighbour without any ground does not pull the wall down to the bottom of the world. */
	private int lower(int low, int x, int z) {
		int height = this.heights[z * 16 + x];
		return height < low && height >= this.floor ? height : low;
	}
}
