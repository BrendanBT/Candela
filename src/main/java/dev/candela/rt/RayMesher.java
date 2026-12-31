package dev.candela.rt;

import dev.candela.world.LightVolume;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** Turns a chunk column into everything a ray can hit: every visible face, with its texture, tint and glow, and a list of its lamps. */
final class RayMesher {
	/** Positions are stored in 64ths of a block. */
	static final float UNITS = 64.0F;
	static final int VERTEX_BYTES = 8;
	static final int QUAD_BYTES = 16;
	/** x, y, z, radius, red, green, blue, light level. */
	static final int LIGHT_FLOATS = 8;
	private static final int PLAIN = 16;
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final Direction[] SIDES = Direction.values();

	/** Native memory the caller frees: corners of all quads, then what they look like. See-through quads come last. */
	record Mesh(@Nullable ByteBuffer vertices, @Nullable ByteBuffer looks, int solid, int cutout, float[] lights) {
		void free() {
			MemoryUtil.memFree(this.vertices);
			MemoryUtil.memFree(this.looks);
		}
	}

	private static final class Quads {
		private short[] corners = new short[16 * 512];
		private int[] looks = new int[4 * 512];
		private int count;

		private void grow() {
			if ((this.count + 1) * 16 > this.corners.length) {
				this.corners = Arrays.copyOf(this.corners, this.corners.length * 2);
				this.looks = Arrays.copyOf(this.looks, this.looks.length * 2);
			}
		}

		private void corner(int index, float x, float y, float z) {
			int at = this.count * 16 + index * 4;
			this.corners[at] = (short) Math.round(x * UNITS);
			this.corners[at + 1] = (short) Math.round(y * UNITS);
			this.corners[at + 2] = (short) Math.round(z * UNITS);
		}

		private void finish(int uv0, int uv1, int uv3, int color, int flags) {
			int at = this.count * 4;
			this.looks[at] = uv0;
			this.looks[at + 1] = uv1;
			this.looks[at + 2] = uv3;
			this.looks[at + 3] = color & 0xFFFFFF | flags << 24;
			this.count++;
		}

		/** Plants have a front and a back in the same place. One of them is enough. */
		private boolean lastRepeats(int first) {
			int last = this.count * 16;
			for (int quad = first; quad < this.count; quad++) {
				boolean same = true;
				for (int i = 0; i < 4 && same; i++) {
					boolean found = false;
					for (int j = 0; j < 4; j++) {
						int a = last + i * 4;
						int b = quad * 16 + j * 4;
						found |= Math.abs(this.corners[a] - this.corners[b]) + Math.abs(this.corners[a + 1] - this.corners[b + 1]) + Math.abs(this.corners[a + 2] - this.corners[b + 2]) < 2;
					}
					same = found;
				}
				if (same) {
					return true;
				}
			}
			return false;
		}
	}

	private final Quads solid = new Quads();
	private final Quads cutout = new Quads();
	private final FloatArrayList lights = new FloatArrayList();
	private final List<BlockStateModelPart> parts = new ArrayList<>();
	private final RandomSource random = RandomSource.create();
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private final @Nullable PalettedContainer<BlockState>[][] sections;
	private final BlockPos corner;
	private final ClientLevel level;
	private final BlockStateModelSet models;
	private final BlockColors colors;
	private final TextureAtlasSprite lava;

	/** {@code sections} are copies of the column itself, then its neighbours at -X, +X, -Z and +Z. Null is air. */
	RayMesher(@Nullable PalettedContainer<BlockState>[][] sections, BlockPos corner, ClientLevel level, BlockStateModelSet models, BlockColors colors, TextureAtlasSprite lava) {
		this.sections = sections;
		this.corner = corner;
		this.level = level;
		this.models = models;
		this.colors = colors;
		this.lava = lava;
	}

	private BlockState at(int x, int y, int z) {
		if (y < 0 || y >= this.sections[0].length * 16) {
			return AIR;
		}
		int column = x < 0 ? 1 : x > 15 ? 2 : z < 0 ? 3 : z > 15 ? 4 : 0;
		PalettedContainer<BlockState> section = this.sections[column][y >> 4];
		return section == null ? AIR : section.get(x & 15, y & 15, z & 15);
	}

	Mesh build() {
		for (int s = 0; s < this.sections[0].length; s++) {
			PalettedContainer<BlockState> section = this.sections[0][s];
			if (section == null) {
				continue;
			}
			for (int y = s * 16; y < s * 16 + 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						BlockState state = section.get(x, y & 15, z);
						if (!state.isAir()) {
							this.block(state, x, y, z);
						}
					}
				}
			}
		}
		int total = this.solid.count + this.cutout.count;
		if (total == 0) {
			return new Mesh(null, null, 0, 0, this.lights.toFloatArray());
		}
		ByteBuffer vertices = MemoryUtil.memAlloc(total * 4 * VERTEX_BYTES);
		vertices.asShortBuffer().put(this.solid.corners, 0, this.solid.count * 16).put(this.cutout.corners, 0, this.cutout.count * 16);
		ByteBuffer looks = MemoryUtil.memAlloc(total * QUAD_BYTES);
		looks.asIntBuffer().put(this.solid.looks, 0, this.solid.count * 4).put(this.cutout.looks, 0, this.cutout.count * 4);
		return new Mesh(vertices, looks, this.solid.count, this.cutout.count, this.lights.toFloatArray());
	}

	private void block(BlockState state, int x, int y, int z) {
		boolean lava = state.getFluidState().is(FluidTags.LAVA);
		boolean solid = state.isSolidRender();
		int hidden = 0;
		boolean leaves = state.getBlock() instanceof LeavesBlock;
		for (Direction side : SIDES) {
			BlockState next = this.at(x + side.getStepX(), y + side.getStepY(), z + side.getStepZ());
			if (next.isSolidRender() || leaves && next.getBlock() instanceof LeavesBlock || lava && next.getFluidState().is(FluidTags.LAVA)) {
				hidden |= 1 << side.ordinal();
			}
		}
		if (hidden == 63 && (solid || leaves || lava)) {
			return;
		}
		this.pos.setWithOffset(this.corner, x, y, z);
		int glow = state.getLightEmission();
		if (glow > 0) {
			this.lamp(state, x, y, z, glow, solid || lava);
		}
		if (lava) {
			float top = this.at(x, y + 1, z).getFluidState().is(FluidTags.LAVA) ? 1.0F : 0.89F;
			this.box(new AABB(0.0, 0.0, 0.0, 1.0, top, 1.0), x, y, z, hidden, 0xFFFFFF, 15, this.lava);
			return;
		}
		if (state.getRenderShape() == RenderShape.MODEL) {
			this.parts.clear();
			this.random.setSeed(state.getSeed(this.pos));
			this.models.get(state).collectParts(this.random, this.parts);
			Vec3 offset = state.getOffset(this.pos);
			float baseX = x + (float) offset.x;
			float baseY = this.corner.getY() + y + (float) offset.y;
			float baseZ = z + (float) offset.z;
			int firstSolid = this.solid.count;
			int firstCutout = this.cutout.count;
			for (BlockStateModelPart part : this.parts) {
				this.quads(part.getQuads(null), state, baseX, baseY, baseZ, glow, firstSolid, firstCutout);
				for (Direction side : SIDES) {
					if ((hidden & 1 << side.ordinal()) == 0) {
						this.quads(part.getQuads(side), state, baseX, baseY, baseZ, glow, -1, -1);
					}
				}
			}
		} else if (state.getBlock() instanceof BaseEntityBlock) {
			// Chests, beds, signs and the like are drawn by code. Their outline in their map colour is close enough.
			for (AABB box : state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) {
				this.box(box, x, y, z, 0, state.getMapColor(this.level, this.pos).col, glow, null);
			}
		}
	}

	private void lamp(BlockState state, int x, int y, int z, int glow, boolean full) {
		AABB box = full || state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() ? new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
			: state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).bounds();
		Vector3f color = LightVolume.emissionColor(this.level, this.pos, state);
		if (state.getFluidState().is(FluidTags.LAVA)) {
			// Lava comes in pools, and every block of it is a lamp.
			color.mul(0.4F);
		}
		Vec3 middle = box.getCenter();
		this.lights.add((float) middle.x + x);
		// Torches burn at the top.
		this.lights.add((float) (full ? middle.y : box.minY + box.getYsize() * 0.8) + y + this.corner.getY());
		this.lights.add((float) middle.z + z);
		this.lights.add(full ? 0.9F : (float) Math.max(Math.max(box.getXsize(), box.getYsize()), box.getZsize()) * 0.6F);
		this.lights.add(color.x);
		this.lights.add(color.y);
		this.lights.add(color.z);
		this.lights.add((float) glow);
	}

	private void quads(List<BakedQuad> quads, BlockState state, float x, float y, float z, int glow, int firstSolid, int firstCutout) {
		for (BakedQuad quad : quads) {
			BakedQuad.MaterialInfo look = quad.materialInfo();
			// Light passes through glass and ice.
			if (look.layer() == ChunkSectionLayer.TRANSLUCENT) {
				continue;
			}
			boolean smallEmitter = glow > 0 && !state.isSolidRender();
			boolean opaque = look.layer() == ChunkSectionLayer.SOLID && !smallEmitter;
			Quads out = opaque ? this.solid : this.cutout;
			out.grow();
			for (int i = 0; i < 4; i++) {
				Vector3fc p = quad.position(i);
				out.corner(i, p.x() + x, p.y() + y, p.z() + z);
			}
			if (firstSolid >= 0 && out.lastRepeats(opaque ? firstSolid : firstCutout)) {
				continue;
			}
			int tint = 0xFFFFFF;
			if (look.tintIndex() >= 0) {
				BlockTintSource source = this.colors.getTintSource(state, look.tintIndex());
				if (source != null) {
					tint = source.colorInWorld(state, this.level, this.pos);
				}
			}
			out.finish(uv(quad.packedUV(0)), uv(quad.packedUV(1)), uv(quad.packedUV(3)), tint, Math.max(glow, look.lightEmission()));
		}
	}

	private static int uv(long packed) {
		return uv(UVPair.unpackU(packed), UVPair.unpackV(packed));
	}

	private static int uv(float u, float v) {
		return Math.round(Math.clamp(u, 0.0F, 1.0F) * 65535.0F) | Math.round(Math.clamp(v, 0.0F, 1.0F) * 65535.0F) << 16;
	}

	private void box(AABB box, int x, int y, int z, int hidden, int color, int glow, @Nullable TextureAtlasSprite sprite) {
		float x0 = (float) box.minX + x;
		float x1 = (float) box.maxX + x;
		float y0 = (float) box.minY + y + this.corner.getY();
		float y1 = (float) box.maxY + y + this.corner.getY();
		float z0 = (float) box.minZ + z;
		float z1 = (float) box.maxZ + z;
		this.face(hidden, Direction.DOWN, sprite, color, glow, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
		this.face(hidden, Direction.UP, sprite, color, glow, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0);
		this.face(hidden, Direction.NORTH, sprite, color, glow, x0, y0, z0, x0, y1, z0, x1, y1, z0, x1, y0, z0);
		this.face(hidden, Direction.SOUTH, sprite, color, glow, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
		this.face(hidden, Direction.WEST, sprite, color, glow, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
		this.face(hidden, Direction.EAST, sprite, color, glow, x1, y0, z0, x1, y1, z0, x1, y1, z1, x1, y0, z1);
	}

	private void face(int hidden, Direction side, @Nullable TextureAtlasSprite sprite, int color, int glow, float... p) {
		if ((hidden & 1 << side.ordinal()) != 0) {
			return;
		}
		this.solid.grow();
		for (int i = 0; i < 4; i++) {
			this.solid.corner(i, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]);
		}
		if (sprite == null) {
			this.solid.finish(0, 0, 0, color, glow | PLAIN);
		} else {
			this.solid.finish(uv(sprite.getU0(), sprite.getV0()), uv(sprite.getU1(), sprite.getV0()), uv(sprite.getU0(), sprite.getV1()), color, glow);
		}
	}
}
