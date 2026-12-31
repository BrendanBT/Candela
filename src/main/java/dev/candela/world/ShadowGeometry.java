package dev.candela.world;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.candela.Feature;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Keeps shadow quads for the chunks around the camera. Independent of the terrain renderer, so Sodium changes nothing. */
public final class ShadowGeometry {
	public static final int BOXES = 0;
	public static final int PLANTS = 1;
	public static final int BLOCKS = 2;
	/** Ground this far below the lowest surface can neither cast nor reveal a visible shadow. */
	private static final int BURIED_MARGIN = 32;
	private static final int MAX_PENDING = 16;
	private static final double MAX_ANCHOR_DISTANCE = 4096.0;

	public static final class Column {
		private boolean dirty = true;
		private boolean pending;
		public final int x;
		public final int z;
		private final @Nullable GpuBuffer[] buffers = new GpuBuffer[3];
		private final int[] quads = new int[3];

		private Column(int x, int z) {
			this.x = x;
			this.z = z;
		}

		/** Layer is {@link #BOXES}, {@link #PLANTS} or {@link #BLOCKS}. */
		public @Nullable GpuBuffer buffer(int layer) {
			return this.buffers[layer];
		}

		public int quads(int layer) {
			return this.quads[layer];
		}

		private void close() {
			for (int i = 0; i < 3; i++) {
				if (this.buffers[i] != null) {
					this.buffers[i].close();
					this.buffers[i] = null;
				}
				this.quads[i] = 0;
			}
		}

		private void set(int layer, @Nullable ByteBuffer vertices) {
			if (vertices != null) {
				this.quads[layer] = vertices.remaining() / (4 * (layer == BOXES ? 3 : 5) * Float.BYTES);
				this.buffers[layer] = RenderSystem.getDevice().createBuffer(() -> "Candela shadow column", GpuBuffer.USAGE_VERTEX, vertices);
			}
		}
	}

	private record Result(long key, Column column, ColumnMesher.@Nullable Mesh mesh) {
	}

	private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
	private final Queue<Result> results = new ConcurrentLinkedQueue<>();
	private @Nullable ClientLevel level;
	private BlockPos anchor = BlockPos.ZERO;
	private int pending;
	private int version;
	private boolean plants;
	private boolean blocks;

	/** Vertex positions are relative to this, so floats stay precise far from the world origin. */
	public BlockPos anchor() {
		return this.anchor;
	}

	/** Changes whenever the geometry does. */
	public int version() {
		return this.version;
	}

	public Collection<Column> columns() {
		return this.columns.values();
	}

	public void blockChanged(BlockPos pos, BlockState before, BlockState after) {
		if (ColumnMesher.changesShadow(before, after)) {
			this.markDirty(pos.getX() >> 4, pos.getZ() >> 4);
		}
	}

	public void markDirty(int chunkX, int chunkZ) {
		Column column = this.columns.get(ChunkPos.pack(chunkX, chunkZ));
		if (column != null) {
			column.dirty = true;
		}
	}

	public void clear() {
		this.columns.values().forEach(Column::close);
		this.columns.clear();
		this.version++;
	}

	public void update(ClientLevel level, Vec3 camera, int radius) {
		if (level != this.level || camera.distanceToSqr(Vec3.atLowerCornerOf(this.anchor)) > MAX_ANCHOR_DISTANCE * MAX_ANCHOR_DISTANCE) {
			this.clear();
			this.level = level;
			this.anchor = new BlockPos((int) Math.floor(camera.x) & ~15, 0, (int) Math.floor(camera.z) & ~15);
		}

		if (this.plants != Feature.PLANT_SHADOWS.on() || this.blocks != Feature.BLOCK_SHADOWS.on()) {
			this.plants = Feature.PLANT_SHADOWS.on();
			this.blocks = Feature.BLOCK_SHADOWS.on();
			this.columns.values().forEach(column -> column.dirty = true);
		}

		boolean steady = this.columns.size() >= 25;
		long deadline = System.nanoTime() + (steady ? 350_000L : 900_000L);
		int maxAccept = steady ? 3 : MAX_PENDING;
		for (int i = 0; i < maxAccept; i++) {
			Result result = this.results.poll();
			if (result == null) {
				break;
			}
			this.accept(result);
			if (System.nanoTime() >= deadline) break;
		}

		int centerX = (int) Math.floor(camera.x) >> 4;
		int centerZ = (int) Math.floor(camera.z) >> 4;
		this.columns.long2ObjectEntrySet().removeIf(entry -> {
			int dx = Math.abs(ChunkPos.getX(entry.getLongKey()) - centerX);
			int dz = Math.abs(ChunkPos.getZ(entry.getLongKey()) - centerZ);
			if (Math.max(dx, dz) <= radius + 1) {
				return false;
			}
			entry.getValue().close();
			this.version++;
			return true;
		});

		// Nearest rings first.
		int pendingBefore = this.pending;
		int maxDispatch = steady ? 3 : MAX_PENDING;
		dispatch:
		for (int ring = 0; ring <= radius && this.pending < MAX_PENDING && this.pending - pendingBefore < maxDispatch; ring++) {
			for (int dx = -ring; dx <= ring && this.pending < MAX_PENDING && this.pending - pendingBefore < maxDispatch; dx++) {
				for (int dz = -ring; dz <= ring && this.pending < MAX_PENDING && this.pending - pendingBefore < maxDispatch; dz += Math.abs(dx) == ring || ring == 0 ? 1 : 2 * ring) {
					this.build(level, centerX + dx, centerZ + dz);
					if (this.pending > pendingBefore && System.nanoTime() >= deadline) break dispatch;
				}
			}
		}
	}

	private void build(ClientLevel level, int chunkX, int chunkZ) {
		long key = ChunkPos.pack(chunkX, chunkZ);
		Column column = this.columns.get(key);
		if (this.pending >= MAX_PENDING || column != null && (column.pending || !column.dirty)) {
			return;
		}
		LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
		if (chunk == null) {
			return;
		}
		if (column == null) {
			this.columns.put(key, column = new Column(chunkX, chunkZ));
		}
		column.dirty = false;
		column.pending = true;
		this.pending++;

		int lowest = Integer.MAX_VALUE;
		for (int i = 0; i < 256; i++) {
			lowest = Math.min(lowest, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, i & 15, i >> 4));
		}
		LevelChunkSection[] sections = chunk.getSections();
		int first = Math.clamp((lowest - BURIED_MARGIN - level.getMinY()) >> 4, 0, sections.length - 1);
		// Copy on this thread: chunk data must not be read while the game may be changing it.
		@SuppressWarnings("unchecked")
		PalettedContainer<BlockState>[] copies = new PalettedContainer[sections.length - first];
		for (int i = first; i < sections.length; i++) {
			copies[i - first] = sections[i].hasOnlyAir() ? null : sections[i].getStates().copy();
		}

		float x = (chunkX << 4) - this.anchor.getX();
		float y = level.getMinY() + first * 16;
		float z = (chunkZ << 4) - this.anchor.getZ();
		Column target = column;
		BlockPos corner = new BlockPos(chunkX << 4, (int) y, chunkZ << 4);
		BlockStateModelSet models = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
		boolean plants = this.plants;
		boolean blocks = this.blocks;
		Util.backgroundExecutor().execute(() -> {
			ColumnMesher.Mesh mesh = null;
			try {
				mesh = ColumnMesher.mesh(copies, x, y, z, corner, models, plants, blocks);
			} finally {
				this.results.add(new Result(key, target, mesh));
			}
		});
	}

	private void accept(Result result) {
		this.pending--;
		result.column.pending = false;
		try {
			// The column may have been evicted or the level changed while the mesh was being built.
			if (this.columns.get(result.key) != result.column) {
				return;
			}
			result.column.close();
			if (result.mesh != null) {
				result.column.set(BOXES, result.mesh.boxes());
				result.column.set(PLANTS, result.mesh.plants());
				result.column.set(BLOCKS, result.mesh.blocks());
			}
			this.version++;
		} finally {
			if (result.mesh != null) {
				result.mesh.free();
			}
		}
	}
}
