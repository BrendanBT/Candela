package dev.candela.world;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.HangingRootsBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Turns one chunk column into the smallest set of quads that can cast a sun shadow. The sun and moon only travel
 * in the X/Y plane and always shine from above, so just the top and the two X sides can ever face them.
 */
final class ColumnMesher {
	private static final Set<ChunkSectionLayer> SEE_THROUGH = Set.of(ChunkSectionLayer.TRANSLUCENT);

	/** Native memory the caller frees. Boxes hold positions only, the other two also texture coordinates. */
	record Mesh(@Nullable ByteBuffer boxes, @Nullable ByteBuffer plants, @Nullable ByteBuffer blocks) {
		void free() {
			MemoryUtil.memFree(this.boxes);
			MemoryUtil.memFree(this.plants);
			MemoryUtil.memFree(this.blocks);
		}
	}

	private float[] vertices = new float[12 * 1024];
	private int size;
	private final FloatArrayList plants = new FloatArrayList();
	private final FloatArrayList blocks = new FloatArrayList();
	private final List<BlockStateModelPart> parts = new ArrayList<>();
	private final RandomSource random = RandomSource.create();
	private final float originX;
	private final float originY;
	private final float originZ;

	private ColumnMesher(float originX, float originY, float originZ) {
		this.originX = originX;
		this.originY = originY;
		this.originZ = originZ;
	}

	/** Safe off-thread when given copied sections. Null entries are air. Without models, plants and small blocks are left out. */
	static Mesh mesh(@Nullable PalettedContainer<BlockState>[] sections, float originX, float originY, float originZ,
			BlockPos corner, @Nullable BlockStateModelSet models, boolean plants, boolean blocks) {
		ColumnMesher mesher = new ColumnMesher(originX, originY, originZ);
		mesher.build(sections, corner, models, plants, blocks);
		return new Mesh(copy(mesher.vertices, mesher.size), copy(mesher.plants.elements(), mesher.plants.size()), copy(mesher.blocks.elements(), mesher.blocks.size()));
	}

	private static @Nullable ByteBuffer copy(float[] vertices, int size) {
		if (size == 0) {
			return null;
		}
		ByteBuffer out = MemoryUtil.memAlloc(size * Float.BYTES);
		out.asFloatBuffer().put(vertices, 0, size);
		return out;
	}

	static boolean isFull(BlockState state) {
		return state.isSolidRender() || state.getBlock() instanceof LeavesBlock;
	}

	private static boolean isPartial(BlockState state) {
		return state.canOcclude() && state.getRenderShape() != RenderShape.INVISIBLE;
	}

	static boolean isPlant(BlockState state) {
		Block block = state.getBlock();
		return block instanceof VegetationBlock || block instanceof VineBlock || block instanceof SugarCaneBlock || block instanceof BambooStalkBlock
			|| block instanceof GrowingPlantBlock || block instanceof MultifaceBlock || block instanceof HangingRootsBlock;
	}

	/** Has a shape worth drawing from its model. Carpets and rails are too flat, and lamps would shade their own light. */
	private static boolean isModel(BlockState state) {
		if (state.isAir() || !state.getFluidState().isEmpty() || state.getLightEmission() > 0) {
			return false;
		}
		VoxelShape shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
		return isPlant(state) || !shape.isEmpty() && shape.max(Direction.Axis.Y) > 0.1;
	}

	/** False for changes like flowing water, which would otherwise rebuild shadows constantly. */
	static boolean changesShadow(BlockState before, BlockState after) {
		boolean full = isFull(after);
		if (isFull(before) != full) {
			return true;
		}
		return !full && (isModel(before) || isModel(after)
			|| (isPartial(before) || isPartial(after)) && before.getOcclusionShape() != after.getOcclusionShape());
	}

	private void build(@Nullable PalettedContainer<BlockState>[] sections, BlockPos corner, @Nullable BlockStateModelSet models, boolean plants, boolean blocks) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int height = sections.length * 16;
		// One 16-bit mask of full blocks along X for every (y, z).
		int[] full = new int[(height + 1) * 16];
		for (int s = 0; s < sections.length; s++) {
			PalettedContainer<BlockState> section = sections[s];
			if (section == null) {
				continue;
			}
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					int mask = 0;
					for (int x = 0; x < 16; x++) {
						BlockState state = section.get(x, y, z);
						if (state.isAir()) {
							continue;
						}
						if (isFull(state)) {
							mask |= 1 << x;
						} else if (isPartial(state) && !state.getOcclusionShape().isEmpty()) {
							for (AABB box : state.getOcclusionShape().toAabbs()) {
								this.box(box, x, s * 16 + y, z);
							}
						} else if (isModel(state)) {
							boolean plant = isPlant(state);
							if (plant ? !plants : !blocks) {
								continue;
							}
							if (state.getRenderShape() == RenderShape.MODEL) {
								pos.setWithOffset(corner, x, s * 16 + y, z);
								this.model(state, models.get(state), pos, x, s * 16 + y, z, plant ? this.plants : this.blocks);
							} else if (state.getBlock() instanceof BaseEntityBlock) {
								// Chests, beds, signs and the like are drawn by code. Their outline is close enough.
								for (AABB box : state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) {
									this.box(box, x, s * 16 + y, z);
								}
							}
						}
					}
					full[(s * 16 + y) * 16 + z] = mask;
				}
			}
		}

		int[] rows = new int[16];
		for (int y = 0; y < height; y++) {
			int any = 0;
			for (int z = 0; z < 16; z++) {
				rows[z] = full[y * 16 + z] & ~full[(y + 1) * 16 + z];
				any |= rows[z];
			}
			if (any != 0) {
				float top = y + 1;
				greedy(rows, 16, (x, width, z, depth) -> this.top(x, x + width, top, z, z + depth));
			}
		}

		int[] west = new int[height];
		int[] east = new int[height];
		for (int x = 0; x < 16; x++) {
			int planeX = x;
			for (int y = 0; y < height; y++) {
				west[y] = 0;
				east[y] = 0;
				for (int z = 0; z < 16; z++) {
					int row = full[y * 16 + z];
					west[y] |= ((row & ~(row << 1)) >> x & 1) << z;
					east[y] |= ((row & ~(row >> 1)) >> x & 1) << z;
				}
			}
			greedy(west, height, (z, depth, y, tall) -> this.side(planeX, y, y + tall, z, z + depth));
			greedy(east, height, (z, depth, y, tall) -> this.side(planeX + 1, y, y + tall, z, z + depth));
		}
	}

	private void model(BlockState state, BlockStateModel model, BlockPos pos, int x, int y, int z, FloatArrayList out) {
		this.parts.clear();
		this.random.setSeed(state.getSeed(pos));
		model.collectParts(this.random, this.parts);
		Vec3 offset = state.getOffset(pos);
		float baseX = this.originX + x + (float) offset.x;
		float baseY = this.originY + y + (float) offset.y;
		float baseZ = this.originZ + z + (float) offset.z;
		int before = out.size();
		for (BlockStateModelPart part : this.parts) {
			this.quads(part.getQuads(null), baseX, baseY, baseZ, out, before);
			for (Direction side : Direction.values()) {
				this.quads(part.getQuads(side), baseX, baseY, baseZ, out, before);
			}
		}
	}

	private void quads(List<BakedQuad> quads, float x, float y, float z, FloatArrayList out, int first) {
		for (BakedQuad quad : quads) {
			if (SEE_THROUGH.contains(quad.materialInfo().layer()) || this.isBack(quad, x, y, z, out, first)) {
				continue;
			}
			for (int i = 0; i < 4; i++) {
				Vector3fc corner = quad.position(i);
				out.add(corner.x() + x);
				out.add(corner.y() + y);
				out.add(corner.z() + z);
				out.add(UVPair.unpackU(quad.packedUV(i)));
				out.add(UVPair.unpackV(quad.packedUV(i)));
			}
		}
	}

	/** Plants have a front and a back in the same place. One of them is enough. */
	private boolean isBack(BakedQuad quad, float x, float y, float z, FloatArrayList out, int first) {
		for (int i = first; i < out.size(); i += 20) {
			boolean same = true;
			for (int corner = 0; corner < 4 && same; corner++) {
				Vector3fc p = quad.position(corner);
				boolean found = false;
				for (int other = 0; other < 4; other++) {
					int at = i + other * 5;
					found |= Math.abs(out.getFloat(at) - p.x() - x) + Math.abs(out.getFloat(at + 1) - p.y() - y) + Math.abs(out.getFloat(at + 2) - p.z() - z) < 0.01F;
				}
				same = found;
			}
			if (same) {
				return true;
			}
		}
		return false;
	}

	private interface Rect {
		void emit(int bit, int width, int row, int rows);
	}

	/** Merges set bits into rectangles. Clears {@code rows}. */
	private static void greedy(int[] rows, int count, Rect out) {
		for (int row = 0; row < count; row++) {
			while (rows[row] != 0) {
				int bit = Integer.numberOfTrailingZeros(rows[row]);
				int width = Integer.numberOfTrailingZeros(~(rows[row] >>> bit));
				int mask = (1 << width) - 1 << bit;
				int end = row;
				while (end < count && (rows[end] & mask) == mask) {
					rows[end++] &= ~mask;
				}
				out.emit(bit, width, row, end - row);
			}
		}
	}

	private void box(AABB box, int x, int y, int z) {
		float y0 = (float) box.minY + y;
		float y1 = (float) box.maxY + y;
		float z0 = (float) box.minZ + z;
		float z1 = (float) box.maxZ + z;
		this.top((float) box.minX + x, (float) box.maxX + x, y1, z0, z1);
		this.side((float) box.minX + x, y0, y1, z0, z1);
		this.side((float) box.maxX + x, y0, y1, z0, z1);
	}

	private void top(float x0, float x1, float y, float z0, float z1) {
		this.quad(x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0);
	}

	private void side(float x, float y0, float y1, float z0, float z1) {
		this.quad(x, y0, z0, x, y0, z1, x, y1, z1, x, y1, z0);
	}

	private void quad(float... corners) {
		if (this.size + 12 > this.vertices.length) {
			this.vertices = Arrays.copyOf(this.vertices, this.vertices.length * 2);
		}
		for (int i = 0; i < 12; i += 3) {
			this.vertices[this.size++] = corners[i] + this.originX;
			this.vertices[this.size++] = corners[i + 1] + this.originY;
			this.vertices[this.size++] = corners[i + 2] + this.originZ;
		}
	}
}
