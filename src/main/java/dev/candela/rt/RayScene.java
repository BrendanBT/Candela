package dev.candela.rt;

import dev.candela.Candela;
import dev.candela.world.LightVolume;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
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
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRAccelerationStructure;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureCreateInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureDeviceAddressInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkAccelerationStructureInstanceKHR;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;

/** The world as rays see it: one structure per chunk column, and one above them that is put together again every frame. */
final class RayScene {
	static final int MAX_RADIUS = 8;
	private static final int MAX_COLUMNS = (2 * MAX_RADIUS + 3) * (2 * MAX_RADIUS + 3);
	/** Within this many chunks caves are included, further away only what lies near the surface. */
	private static final int DEEP_RADIUS = 3;
	private static final int BURIED_MARGIN = 24;
	private static final int MAX_PENDING = 6;
	private static final int BUILDS_PER_FRAME = 3;
	/** Lamps are looked up in a grid of 16x16x16 cells of 8 blocks around the camera. */
	static final int GRID = 16;
	static final int CELL = 8;
	static final int CELL_LAMPS = 31;
	private static final int MAX_LAMPS = 8192;
	private static final int LAMP_RING = Vk.FRAMES + 1;

	private static final class Column {
		private final int x;
		private final int z;
		private boolean dirty = true;
		private boolean pending;
		private boolean deep;
		private boolean ready;
		/** A mesh failure was already logged. */
		private boolean failed;
		private long structure;
		private Vk.@Nullable Buffer storage;
		private Vk.@Nullable Buffer geometry;
		private long address;
		private int solid;
		private long looks;
		private float[] lights = new float[0];

		private Column(int x, int z) {
			this.x = x;
			this.z = z;
		}
	}

	private record Result(long key, Column column, RayMesher.@Nullable Mesh mesh) {
	}

	record LampGrid(BlockPos origin, ByteBuffer lamps, ByteBuffer cells, int count) {
	}

	private final Vk vk;
	private final int scratchAlignment;
	private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
	private final Queue<Result> results = new ConcurrentLinkedQueue<>();
	private final Queue<LampGrid> lampResults = new ConcurrentLinkedQueue<>();
	private final Vk.Buffer[] instances = new Vk.Buffer[Vk.FRAMES];
	private final Vk.Buffer[] records = new Vk.Buffer[Vk.FRAMES];
	private Vk.@Nullable Buffer indices;
	private int indexedQuads;
	private long top;
	private @Nullable Vec3 topCamera;
	private int readyRecords;
	private Vk.@Nullable Buffer topStorage;
	private Vk.@Nullable Buffer topScratch;
	private @Nullable ClientLevel level;
	private int pending;
	private boolean lampsDirty;
	private boolean lampsPending;
	// Only one grid builder is in flight. Each filled slot is written before being read.
	private final float[] lampStrength = new float[GRID * GRID * GRID * CELL_LAMPS];
	private @Nullable BlockPos lampCell;
	private final Vk.Buffer[] lampBuffers = new Vk.Buffer[LAMP_RING];
	private final Vk.Buffer[] cellBuffers = new Vk.Buffer[LAMP_RING];
	private int lampSlot;
	Vk.Buffer lamps;
	Vk.Buffer cells;
	BlockPos gridOrigin = BlockPos.ZERO;
	int lampCount;
	int quads;
	/** Blocks around the camera within which everything has been built. */
	float reach;
	long bytes;

	RayScene(Vk vk, int scratchAlignment) {
		this.vk = vk;
		this.scratchAlignment = scratchAlignment;
		for (int i = 0; i < Vk.FRAMES; i++) {
			this.instances[i] = vk.buffer((long) MAX_COLUMNS * VkAccelerationStructureInstanceKHR.SIZEOF,
				KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR, true);
			this.records[i] = vk.buffer(MAX_COLUMNS * 32L, VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, true);
		}
		for (int i = 0; i < LAMP_RING; i++) {
			this.lampBuffers[i] = vk.buffer((long) MAX_LAMPS * 32L, VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, true);
			this.cellBuffers[i] = vk.buffer((long) GRID * GRID * GRID * (CELL_LAMPS + 1) * 4L, VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, true);
		}
		MemoryUtil.memSet(this.cellBuffers[0].mapped(), 0);
		this.lamps = this.lampBuffers[0];
		this.cells = this.cellBuffers[0];
	}

	long top() {
		return this.top;
	}

	Vk.Buffer records(int frame) {
		return this.records[frame];
	}

	int columns() {
		return this.columns.size();
	}

	int pending() {
		return this.pending;
	}

	void blockChanged(BlockPos pos, BlockState before, BlockState after) {
		if (before.isAir() && after.isAir() || before.getBlock() == after.getBlock() && before.getLightEmission() == after.getLightEmission() && !before.getFluidState().isEmpty()) {
			return;
		}
		int x = pos.getX();
		int z = pos.getZ();
		this.markDirty(x >> 4, z >> 4);
		// Faces of the next column may be uncovered.
		if ((x & 15) == 0) {
			this.markDirty((x >> 4) - 1, z >> 4);
		} else if ((x & 15) == 15) {
			this.markDirty((x >> 4) + 1, z >> 4);
		}
		if ((z & 15) == 0) {
			this.markDirty(x >> 4, (z >> 4) - 1);
		} else if ((z & 15) == 15) {
			this.markDirty(x >> 4, (z >> 4) + 1);
		}
	}

	void markDirty(int chunkX, int chunkZ) {
		Column column = this.columns.get(ChunkPos.pack(chunkX, chunkZ));
		if (column != null) {
			column.dirty = true;
		}
	}

	void clear() {
		this.columns.values().forEach(this::release);
		this.columns.clear();
		this.lampsDirty = true;
	}

	private void release(Column column) {
		topCamera = null;
		if (column.structure != 0L) {
			long structure = column.structure;
			this.vk.encoder().queueForDestroy(() -> KHRAccelerationStructure.vkDestroyAccelerationStructureKHR(this.vk.vk, structure, null));
			this.bytes -= column.storage.size() + column.geometry.size();
			column.structure = 0L;
		}
		this.vk.free(column.storage);
		this.vk.free(column.geometry);
		column.storage = null;
		column.geometry = null;
	}

	/** Loads, drops and rebuilds columns, then puts the visible ones together. */
	void update(VkCommandBuffer commands, int frame, ClientLevel level, Vec3 camera, int radius) {
		if (level != this.level) {
			this.clear();
			this.level = level;
		}
		int centerX = (int) Math.floor(camera.x) >> 4;
		int centerZ = (int) Math.floor(camera.z) >> 4;
		this.columns.long2ObjectEntrySet().removeIf(entry -> {
			Column column = entry.getValue();
			if (Math.max(Math.abs(column.x - centerX), Math.abs(column.z - centerZ)) <= radius + 1) {
				return false;
			}
			this.release(column);
			return true;
		});
		long deadline = System.nanoTime() + (reach < 32 ? 900_000L : 400_000L);
		boolean built = false;
		int buildsLimit = this.reach < 32.0F ? BUILDS_PER_FRAME : 1;
		for (int i = 0; i < buildsLimit; i++) {
			Result result = this.results.poll();
			if (result == null) {
				break;
			}
			built |= this.accept(commands, result);
			if (System.nanoTime() >= deadline) break;
		}
		if (built) {
			Vk.barrier(commands);
		}
		// Nearest rings first.
		int meshLimit = this.reach < 32.0F ? MAX_PENDING : 2;
		int previous = this.pending;
		dispatch:
		for (int ring = 0; ring <= radius && this.pending < meshLimit; ring++) {
			for (int dx = -ring; dx <= ring && this.pending < meshLimit; dx++) {
				for (int dz = -ring; dz <= ring && this.pending < meshLimit; dz += Math.abs(dx) == ring || ring == 0 ? 1 : 2 * ring) {
					this.mesh(level, centerX + dx, centerZ + dz, ring);
					if (this.pending > previous && System.nanoTime() >= deadline) break dispatch;
				}
			}
		}
		this.reach = this.finishedRings(level, centerX, centerZ, radius) * 16.0F;
		this.updateLamps(camera);
		// A stationary camera can reuse the TLAS once every ring buffer has its matching records.
		// Removing or replacing any column invalidates the whole set, including changes to empty columns.
		if (!camera.equals(topCamera)) {
			readyRecords = 0;
			topCamera = camera;
		}
		if ((readyRecords & (1 << frame)) == 0) {
			this.buildTop(commands, frame, camera);
			readyRecords |= 1 << frame;
		}
	}

	private int finishedRings(ClientLevel level, int centerX, int centerZ, int radius) {
		for (int ring = 0; ring <= radius; ring++) {
			for (int dx = -ring; dx <= ring; dx++) {
				for (int dz = -ring; dz <= ring; dz += Math.abs(dx) == ring || ring == 0 ? 1 : 2 * ring) {
					Column column = this.columns.get(ChunkPos.pack(centerX + dx, centerZ + dz));
					if (column == null ? level.getChunkSource().getChunk(centerX + dx, centerZ + dz, ChunkStatus.FULL, false) != null : !column.ready) {
						return ring;
					}
				}
			}
		}
		return radius;
	}

	private void mesh(ClientLevel level, int chunkX, int chunkZ, int ring) {
		long key = ChunkPos.pack(chunkX, chunkZ);
		Column column = this.columns.get(key);
		// One chunk of slack, or walking back and forth over a border would rebuild a whole row each time.
		boolean deep = ring <= DEEP_RADIUS || column != null && column.deep && ring <= DEEP_RADIUS + 1;
		if (this.pending >= MAX_PENDING || column != null && (column.pending || !column.dirty && column.deep == deep)) {
			return;
		}
		LevelChunk chunk = level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
		if (chunk == null) {
			return;
		}
		if (column == null) {
			// Insertion may rehash the map and change the instance indices.
			topCamera = null;
			this.columns.put(key, column = new Column(chunkX, chunkZ));
		}
		column.dirty = false;
		column.deep = deep;
		column.pending = true;
		this.pending++;

		int first = 0;
		if (!deep) {
			int lowest = Integer.MAX_VALUE;
			for (int i = 0; i < 256; i++) {
				lowest = Math.min(lowest, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, i & 15, i >> 4));
			}
			first = Math.clamp((lowest - BURIED_MARGIN - level.getMinY()) >> 4, 0, chunk.getSections().length - 1);
		}
		// Copy on this thread: chunk data must not be read while the game may be changing it.
		@SuppressWarnings("unchecked")
		PalettedContainer<BlockState>[][] copies = new PalettedContainer[][] {
			copy(chunk, first), copy(level.getChunkSource().getChunk(chunkX - 1, chunkZ, ChunkStatus.FULL, false), first),
			copy(level.getChunkSource().getChunk(chunkX + 1, chunkZ, ChunkStatus.FULL, false), first),
			copy(level.getChunkSource().getChunk(chunkX, chunkZ - 1, ChunkStatus.FULL, false), first),
			copy(level.getChunkSource().getChunk(chunkX, chunkZ + 1, ChunkStatus.FULL, false), first)
		};
		for (int i = 1; i < 5; i++) {
			if (copies[i] == null) {
				copies[i] = new PalettedContainer[copies[0].length];
			}
		}
		Minecraft client = Minecraft.getInstance();
		BlockStateModelSet models = client.getModelManager().getBlockStateModelSet();
		BlockColors colors = client.getBlockColors();
		TextureAtlasSprite lava = client.getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS).getSprite(Identifier.withDefaultNamespace("block/lava_still"));
		BlockPos corner = new BlockPos(chunkX << 4, level.getMinY() + first * 16, chunkZ << 4);
		Column target = column;
		Util.backgroundExecutor().execute(() -> {
			RayMesher.Mesh mesh = null;
			try {
				mesh = new RayMesher(copies, corner, level, models, colors, lava).build();
			} catch (Exception | LinkageError | AssertionError e) {
				// One broken block model must not stall the reach of every ring beyond it.
				if (!target.failed) {
					target.failed = true;
					Candela.LOGGER.error("Could not mesh column {}, {} for rays", chunkX, chunkZ, e);
				}
			} finally {
				this.results.add(new Result(key, target, mesh));
			}
		});
	}

	@SuppressWarnings("unchecked")
	private static PalettedContainer<BlockState> @Nullable [] copy(@Nullable LevelChunk chunk, int first) {
		if (chunk == null) {
			return null;
		}
		LevelChunkSection[] sections = chunk.getSections();
		PalettedContainer<BlockState>[] copies = new PalettedContainer[sections.length - first];
		for (int i = first; i < sections.length; i++) {
			copies[i - first] = sections[i].hasOnlyAir() ? null : sections[i].getStates().copy();
		}
		return copies;
	}

	private boolean accept(VkCommandBuffer commands, Result result) {
		this.pending--;
		Column column = result.column;
		column.pending = false;
		RayMesher.Mesh mesh = result.mesh;
		if (mesh == null) {
			// Keep whatever was built before; a column never built stays empty.
			column.ready = true;
			return false;
		}
		try {
			// The column may have been dropped or the level changed while it was being built.
			if (this.columns.get(result.key) != column) {
				return false;
			}
			this.release(column);
			column.ready = true;
			if (!Arrays.equals(column.lights, mesh.lights())) {
				column.lights = mesh.lights();
				this.lampsDirty = true;
			}
			if (mesh.vertices() == null) {
				return false;
			}
			this.build(commands, column, mesh);
			return true;
		} finally {
			mesh.free();
		}
	}

	private void build(VkCommandBuffer commands, Column column, RayMesher.Mesh mesh) {
		int total = mesh.solid() + mesh.cutout();
		this.growIndices(total);
		long vertexBytes = mesh.vertices().remaining();
		long size = vertexBytes + mesh.looks().remaining();
		Vk.Buffer staging = this.vk.buffer(size, VK12.VK_BUFFER_USAGE_TRANSFER_SRC_BIT, true);
		staging.mapped().put(0, mesh.vertices(), 0, (int) vertexBytes).put((int) vertexBytes, mesh.looks(), 0, mesh.looks().remaining());
		column.geometry = this.vk.buffer(size, VK12.VK_BUFFER_USAGE_TRANSFER_DST_BIT | VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
			| KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR, false);
		column.solid = mesh.solid();
		column.looks = column.geometry.address() + vertexBytes;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VK12.vkCmdCopyBuffer(commands, staging.handle(), column.geometry.handle(), VkBufferCopy.calloc(1, stack).size(size));
			Vk.barrier(commands);
			this.vk.free(staging);

			int parts = (mesh.solid() > 0 ? 1 : 0) + (mesh.cutout() > 0 ? 1 : 0);
			VkAccelerationStructureGeometryKHR.Buffer geometry = VkAccelerationStructureGeometryKHR.calloc(parts, stack);
			VkAccelerationStructureBuildRangeInfoKHR.Buffer ranges = VkAccelerationStructureBuildRangeInfoKHR.calloc(parts, stack);
			IntBuffer counts = stack.callocInt(parts);
			int part = 0;
			for (int kind = 0; kind < 2; kind++) {
				int quads = kind == 0 ? mesh.solid() : mesh.cutout();
				if (quads == 0) {
					continue;
				}
				geometry.get(part).sType$Default().geometryType(KHRAccelerationStructure.VK_GEOMETRY_TYPE_TRIANGLES_KHR)
					.flags(kind == 0 ? KHRAccelerationStructure.VK_GEOMETRY_OPAQUE_BIT_KHR : KHRAccelerationStructure.VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR);
				geometry.get(part).geometry().triangles().sType$Default().vertexFormat(VK12.VK_FORMAT_R16G16B16A16_SNORM).vertexStride(RayMesher.VERTEX_BYTES)
					.maxVertex(total * 4 - 1).vertexData(address -> address.deviceAddress(column.geometry.address()))
					.indexType(VK12.VK_INDEX_TYPE_UINT32).indexData(address -> address.deviceAddress(this.indices.address()));
				ranges.get(part).primitiveCount(quads * 2).firstVertex(kind == 0 ? 0 : mesh.solid() * 4);
				counts.put(part++, quads * 2);
			}
			VkAccelerationStructureBuildGeometryInfoKHR.Buffer info = VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
			info.get(0).sType$Default().type(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR)
				.mode(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
				.flags(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR).geometryCount(parts).pGeometries(geometry);
			VkAccelerationStructureBuildSizesInfoKHR sizes = VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
			KHRAccelerationStructure.vkGetAccelerationStructureBuildSizesKHR(this.vk.vk, KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, info.get(0), counts, sizes);
			column.storage = this.vk.buffer(sizes.accelerationStructureSize(), KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR, false);
			column.structure = this.create(stack, column.storage, sizes.accelerationStructureSize(), KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR);
			Vk.Buffer scratch = this.vk.buffer(sizes.buildScratchSize() + this.scratchAlignment, VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, false);
			info.get(0).dstAccelerationStructure(column.structure).scratchData(address -> address.deviceAddress(this.align(scratch.address())));
			KHRAccelerationStructure.vkCmdBuildAccelerationStructuresKHR(commands, info, stack.pointers(ranges));
			this.vk.free(scratch);
			column.address = KHRAccelerationStructure.vkGetAccelerationStructureDeviceAddressKHR(this.vk.vk,
				VkAccelerationStructureDeviceAddressInfoKHR.calloc(stack).sType$Default().accelerationStructure(column.structure));
		}
		this.bytes += column.storage.size() + column.geometry.size();
	}

	private long align(long address) {
		return (address + this.scratchAlignment - 1) / this.scratchAlignment * this.scratchAlignment;
	}

	private long create(MemoryStack stack, Vk.Buffer storage, long size, int type) {
		LongBuffer out = stack.callocLong(1);
		Vk.check(KHRAccelerationStructure.vkCreateAccelerationStructureKHR(this.vk.vk,
			VkAccelerationStructureCreateInfoKHR.calloc(stack).sType$Default().buffer(storage.handle()).size(size).type(type), null, out), "ray tracing structure");
		return out.get(0);
	}

	/** All quads share one index list: 0 1 2, 2 3 0, and so on. */
	private void growIndices(int quads) {
		if (quads <= this.indexedQuads) {
			return;
		}
		this.vk.free(this.indices);
		this.indexedQuads = Math.max(quads, this.indexedQuads * 2);
		this.indexedQuads = Math.max(this.indexedQuads, 32768);
		this.indices = this.vk.buffer(this.indexedQuads * 24L, KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR, true);
		IntBuffer out = this.indices.mapped().asIntBuffer();
		for (int i = 0; i < this.indexedQuads; i++) {
			int v = i * 4;
			out.put(v).put(v + 1).put(v + 2).put(v + 2).put(v + 3).put(v);
		}
	}

	private void buildTop(VkCommandBuffer commands, int frame, Vec3 camera) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			VkAccelerationStructureInstanceKHR.Buffer out = VkAccelerationStructureInstanceKHR.create(MemoryUtil.memAddress(this.instances[frame].mapped()), MAX_COLUMNS);
			ByteBuffer records = this.records[frame].mapped();
			int count = 0;
			float scale = 32767.0F / RayMesher.UNITS;
			this.quads = 0;
			for (Column column : this.columns.values()) {
				if (column.structure == 0L || count == MAX_COLUMNS) {
					continue;
				}
				float x = (float) ((column.x << 4) - camera.x);
				float y = (float) -camera.y;
				float z = (float) ((column.z << 4) - camera.z);
				VkAccelerationStructureInstanceKHR instance = out.get(count);
				instance.transform().matrix().put(0, scale).put(1, 0.0F).put(2, 0.0F).put(3, x).put(4, 0.0F).put(5, scale).put(6, 0.0F).put(7, y)
					.put(8, 0.0F).put(9, 0.0F).put(10, scale).put(11, z);
				instance.instanceCustomIndex(count).mask(255).instanceShaderBindingTableRecordOffset(0)
					.flags(KHRAccelerationStructure.VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR).accelerationStructureReference(column.address);
				records.putLong(count * 32, column.geometry.address()).putLong(count * 32 + 8, column.looks).putInt(count * 32 + 16, column.solid);
				records.putInt(count * 32 + 20, 0).putInt(count * 32 + 24, 0).putInt(count * 32 + 28, 0);
				this.quads += (int) ((column.geometry.size()) / (4 * RayMesher.VERTEX_BYTES + RayMesher.QUAD_BYTES));
				count++;
			}
			VkAccelerationStructureGeometryKHR.Buffer geometry = VkAccelerationStructureGeometryKHR.calloc(1, stack).sType$Default()
				.geometryType(KHRAccelerationStructure.VK_GEOMETRY_TYPE_INSTANCES_KHR);
			geometry.geometry().instances().sType$Default().data(address -> address.deviceAddress(this.instances[frame].address()));
			VkAccelerationStructureBuildGeometryInfoKHR.Buffer info = VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
			info.get(0).sType$Default().type(KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR)
				.mode(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR)
				.flags(KHRAccelerationStructure.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR).geometryCount(1).pGeometries(geometry);
			if (this.top == 0L) {
				VkAccelerationStructureBuildSizesInfoKHR sizes = VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
				KHRAccelerationStructure.vkGetAccelerationStructureBuildSizesKHR(this.vk.vk, KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR,
					info.get(0), stack.ints(MAX_COLUMNS), sizes);
				this.topStorage = this.vk.buffer(sizes.accelerationStructureSize(), KHRAccelerationStructure.VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR, false);
				this.topScratch = this.vk.buffer(sizes.buildScratchSize() + this.scratchAlignment, VK12.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, false);
				this.top = this.create(stack, this.topStorage, sizes.accelerationStructureSize(), KHRAccelerationStructure.VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR);
			}
			info.get(0).dstAccelerationStructure(this.top).scratchData(address -> address.deviceAddress(this.align(this.topScratch.address())));
			KHRAccelerationStructure.vkCmdBuildAccelerationStructuresKHR(commands, info,
				stack.pointers(VkAccelerationStructureBuildRangeInfoKHR.calloc(1, stack).primitiveCount(count)));
			Vk.barrier(commands);
		}
	}

	private void updateLamps(Vec3 camera) {
		for (LampGrid grid; (grid = this.lampResults.poll()) != null; ) {
			this.lampsPending = false;
			this.lampSlot = (this.lampSlot + 1) % LAMP_RING;
			this.lamps = this.lampBuffers[this.lampSlot];
			this.cells = this.cellBuffers[this.lampSlot];
			this.lamps.mapped().put(0, grid.lamps, 0, grid.lamps.remaining());
			this.cells.mapped().put(0, grid.cells, 0, grid.cells.remaining());
			this.gridOrigin = grid.origin;
			this.lampCount = grid.count;
			MemoryUtil.memFree(grid.lamps);
			MemoryUtil.memFree(grid.cells);
		}
		BlockPos cell = new BlockPos((int) Math.floor(camera.x / 16.0), (int) Math.floor(camera.y / 16.0), (int) Math.floor(camera.z / 16.0));
		if (this.lampsPending || !this.lampsDirty && cell.equals(this.lampCell)) {
			return;
		}
		this.lampsPending = true;
		this.lampsDirty = false;
		this.lampCell = cell;
		record Source(int x, int z, float[] lights) {
		}
		List<Source> sources = new ArrayList<>();
		for (Column column : this.columns.values()) {
			if (column.lights.length > 0) {
				sources.add(new Source(column.x << 4, column.z << 4, column.lights));
			}
		}
		int half = GRID * CELL / 2;
		BlockPos origin = new BlockPos(cell.getX() * 16 + 8 - half, cell.getY() * 16 + 8 - half, cell.getZ() * 16 + 8 - half);
		Util.backgroundExecutor().execute(() -> {
			ByteBuffer lamps = MemoryUtil.memAlloc(MAX_LAMPS * 32);
			ByteBuffer cells = MemoryUtil.memCalloc(GRID * GRID * GRID * (CELL_LAMPS + 1) * 4);
			float[] strength = this.lampStrength;
			int count = 0;
			for (Source source : sources) {
				for (int i = 0; i < source.lights.length && count < MAX_LAMPS; i += RayMesher.LIGHT_FLOATS) {
					float x = source.lights[i] + source.x - origin.getX();
					float y = source.lights[i + 1] - origin.getY();
					float z = source.lights[i + 2] + source.z - origin.getZ();
					float reach = LightVolume.emitterReach((int) source.lights[i + 7]);
					if (addLamp(cells, strength, count, x, y, z, reach)) {
						lamps.putFloat(x).putFloat(y).putFloat(z).putFloat(source.lights[i + 3])
							.putFloat(source.lights[i + 4]).putFloat(source.lights[i + 5]).putFloat(source.lights[i + 6]).putFloat(reach);
						count++;
					}
				}
			}
			if (count == 0) {
				lamps.putLong(0L).putLong(0L).putLong(0L).putLong(0L);
			}
			// Sort each cell's lamps strongest-first so secondary bounces can inspect only the top contributors.
			int totalCells = GRID * GRID * GRID;
			for (int c = 0; c < totalCells; c++) {
				int at = c * (CELL_LAMPS + 1);
				int filled = cells.getInt(at * 4);
				int sBase = c * CELL_LAMPS;
				for (int i = 1; i < filled; i++) {
					float sKey = strength[sBase + i];
					int lKey = cells.getInt((at + 1 + i) * 4);
					int j = i - 1;
					while (j >= 0 && strength[sBase + j] < sKey) {
						strength[sBase + j + 1] = strength[sBase + j];
						cells.putInt((at + 2 + j) * 4, cells.getInt((at + 1 + j) * 4));
						j--;
					}
					strength[sBase + j + 1] = sKey;
					cells.putInt((at + 2 + j) * 4, lKey);
				}
			}
			lamps.flip();
			this.lampResults.add(new LampGrid(origin, lamps, cells, count));
		});
	}

	/** Lists a lamp in every cell its light reaches. Full cells keep whatever shines strongest into them. */
	private static boolean addLamp(ByteBuffer cells, float[] strength, int index, float x, float y, float z, float reach) {
		int x0 = Math.max((int) Math.floor((x - reach) / CELL), 0);
		int x1 = Math.min((int) Math.floor((x + reach) / CELL), GRID - 1);
		int y0 = Math.max((int) Math.floor((y - reach) / CELL), 0);
		int y1 = Math.min((int) Math.floor((y + reach) / CELL), GRID - 1);
		int z0 = Math.max((int) Math.floor((z - reach) / CELL), 0);
		int z1 = Math.min((int) Math.floor((z + reach) / CELL), GRID - 1);
		boolean used = false;
		for (int cz = z0; cz <= z1; cz++) {
			for (int cy = y0; cy <= y1; cy++) {
				for (int cx = x0; cx <= x1; cx++) {
					float dx = Math.max(Math.max(cx * CELL - x, x - (cx + 1) * CELL), 0.0F);
					float dy = Math.max(Math.max(cy * CELL - y, y - (cy + 1) * CELL), 0.0F);
					float dz = Math.max(Math.max(cz * CELL - z, z - (cz + 1) * CELL), 0.0F);
					float distance = dx * dx + dy * dy + dz * dz;
					if (distance >= reach * reach) {
						continue;
					}
					float power = reach / (4.0F + distance);
					int cell = cx + GRID * (cy + GRID * cz);
					int at = cell * (CELL_LAMPS + 1);
					int filled = cells.getInt(at * 4);
					int slot = filled;
					if (filled == CELL_LAMPS) {
						slot = 0;
						for (int i = 1; i < CELL_LAMPS; i++) {
							if (strength[cell * CELL_LAMPS + i] < strength[cell * CELL_LAMPS + slot]) {
								slot = i;
							}
						}
						if (strength[cell * CELL_LAMPS + slot] >= power) {
							continue;
						}
					} else {
						cells.putInt(at * 4, filled + 1);
					}
					strength[cell * CELL_LAMPS + slot] = power;
					cells.putInt((at + 1 + slot) * 4, index);
					used = true;
				}
			}
		}
		return used;
	}
}
