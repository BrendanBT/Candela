package dev.candela.distant.span;

import dev.candela.distant.BlockPalette;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;

/** Walks every column of a chunk from the top down and records its runs of blocks. */
public final class ChunkSpans {
	/** Most spans of a single-block column. */
	public static final int CAP = 12;
	/** How many blocks of a span, at most, its side colour is taken from. */
	private static final int SAMPLES = 6;

	private final ChunkInput chunk;
	private final ChunkBuilder out = new ChunkBuilder(256);
	private final SpanColumn column = new SpanColumn();
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	// The run being collected.
	private Material material;
	private int top;
	private int bottom;
	private int color;
	private int sky;
	private int block;

	private ChunkSpans(ChunkInput chunk) {
		this.chunk = chunk;
	}

	/** Call on the thread that owns the chunk. */
	public static ChunkData of(ChunkAccess chunk) {
		Level level = chunk instanceof LevelChunk loaded ? loaded.getLevel() : null;
		int x = chunk.getPos().getMinBlockX();
		int z = chunk.getPos().getMinBlockZ();
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		ChunkInput.Light light = level == null ? (bx, by, bz) -> 240 : (bx, by, bz) -> {
			at.set(x + bx, by, z + bz);
			return level.getBrightness(LightLayer.SKY, at) << 4 | level.getBrightness(LightLayer.BLOCK, at);
		};
		return of(new ChunkInput(chunk.getPos().x(), chunk.getPos().z(), chunk.getSections(), chunk.getMinY(), light));
	}

	public static ChunkData of(ChunkInput chunk) {
		return new ChunkSpans(chunk).build();
	}

	private ChunkData build() {
		SpanColumn[] columns = new SpanColumn[256];
		byte[] plants = new byte[256];
		int ceiling = this.chunk.ceiling();
		for (int i = 0; i < 256; i++) {
			this.column.count = 0;
			plants[i] = this.walk(i & 15, i >> 4, ceiling);
			this.column.reverse();
			columns[i] = new SpanColumn();
			for (int n = 0; n < this.column.count; n++) {
				columns[i].add(this.column.spans[n]);
			}
		}
		HiddenAir.fill(columns, this.chunk);
		for (int i = 0; i < 256; i++) {
			columns[i].cap(CAP);
			this.out.add(columns[i].spans, columns[i].count, plants[i]);
		}
		return this.out.build(false);
	}

	private byte walk(int x, int z, int ceiling) {
		int min = this.chunk.getMinY();
		this.material = null;
		byte plant = 0;
		boolean first = true;
		BlockState above = Blocks.AIR.defaultBlockState();
		for (int y = ceiling - 1; y >= min; y--) {
			if ((y & 15) == 15 && this.chunk.emptySection(y)) {
				this.flush(x, z);
				above = Blocks.AIR.defaultBlockState();
				y -= 15;
				continue;
			}
			BlockState state = this.chunk.state(x, y, z);
			if (!Heightmap.Types.MOTION_BLOCKING.isOpaque().test(state)) {
				this.flush(x, z);
				above = state;
				continue;
			}
			Material next = Material.of(state);
			boolean snowed = above.is(Blocks.SNOW);
			if (snowed) {
				next = Material.SNOW;
			}
			// Earth under turf is part of the same run, so plain ground stays one span.
			if (this.material == Material.GRASS && next == Material.EARTH && this.bottom == y + 1) {
				next = Material.GRASS;
			}
			if (next != this.material || this.bottom != y + 1) {
				this.flush(x, z);
				this.start(x, y, z, next, snowed ? above : state);
				if (first) {
					plant = plant(above);
					first = false;
				}
			}
			this.bottom = y;
			above = state;
		}
		this.flush(x, z);
		return plant;
	}

	private void start(int x, int y, int z, Material next, BlockState state) {
		this.material = next;
		this.top = y + 1;
		this.pos.set((this.chunk.chunkX << 4) + x, y, (this.chunk.chunkZ << 4) + z);
		this.color = BlockPalette.color(state, this.chunk, this.pos) & 0xFFFFFF;
		int light = this.chunk.light(x, Math.min(y + 1, this.chunk.getMinY() + this.chunk.getHeight() - 1), z);
		this.sky = light >> 4;
		this.block = light & 15;
	}

	private void flush(int x, int z) {
		if (this.material == null) {
			return;
		}
		int side = this.out.side(this.sideColor(x, z));
		this.column.add(Span.of(this.bottom, this.top, this.color, side, this.material, this.sky, this.block, Span.FULL));
		this.material = null;
	}

	/** The average of the blocks under the top one, so that one odd block does not colour a whole wall. */
	private int sideColor(int x, int z) {
		int height = this.top - this.bottom;
		if (height <= 1 || this.material == Material.WATER) {
			return this.color;
		}
		// Only what is near the top of a tall run shows in cliffs often enough to matter.
		int count = Math.min(height - 1, SAMPLES);
		int step = Math.max((height - 1) / count, 1);
		int red = 0;
		int green = 0;
		int blue = 0;
		for (int i = 0; i < count; i++) {
			int y = this.top - 2 - i * step;
			this.pos.set((this.chunk.chunkX << 4) + x, y, (this.chunk.chunkZ << 4) + z);
			int sample = BlockPalette.color(this.chunk.state(x, y, z), this.chunk, this.pos);
			red += sample >> 16 & 255;
			green += sample >> 8 & 255;
			blue += sample & 255;
		}
		return red / count << 16 | green / count << 8 | blue / count;
	}

	private static byte plant(BlockState above) {
		if (above.is(Blocks.TALL_GRASS) || above.is(Blocks.LARGE_FERN) || above.is(BlockTags.FLOWERS) && !above.is(BlockTags.SMALL_FLOWERS)) {
			return ChunkData.TALL_PLANT;
		}
		return above.is(Blocks.SHORT_GRASS) || above.is(Blocks.FERN) || above.is(Blocks.DEAD_BUSH) || above.is(BlockTags.SMALL_FLOWERS)
			? ChunkData.SHORT_PLANT : 0;
	}
}
