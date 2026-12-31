package dev.candela.distant;

import dev.candela.distant.span.ChunkData;
import dev.candela.distant.span.SpanCodec;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/** A region's file of format 5: the chunks as 2x2 cells, then as single blocks. */
final class SpanFile {
	private static final int MAGIC = 0x43464152;
	private static final int FORMAT = 5;

	private SpanFile() {
	}

	/** Merges the 2x2 cells, or with single set the single blocks, into the region. */
	static void read(Path file, FarRegion region, boolean single) throws IOException {
		if (!Files.exists(file)) {
			return;
		}
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(Files.newInputStream(file))))) {
			if (in.readInt() != MAGIC || in.readInt() != FORMAT) {
				throw new IOException("Not a distant terrain file of this version");
			}
			ChunkData[] pairs = chunks(in, 64);
			region.merge(false, pairs);
			if (single) {
				region.merge(true, chunks(in, 256));
			}
		}
	}

	private static ChunkData[] chunks(DataInputStream in, int columns) throws IOException {
		long[] present = new long[4];
		for (int i = 0; i < 4; i++) {
			present[i] = in.readLong();
		}
		ChunkData[] chunks = new ChunkData[256];
		for (int i = 0; i < 256; i++) {
			if ((present[i >> 6] >>> i & 1L) != 0L) {
				chunks[i] = SpanCodec.read(in, columns);
			}
		}
		return chunks;
	}

	static void write(Path file, FarRegion region) throws IOException {
		Files.createDirectories(file.getParent());
		Path partial = file.resolveSibling(file.getFileName() + ".tmp");
		Deflater deflater = new Deflater(Deflater.BEST_SPEED);
		try {
			try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new DeflaterOutputStream(Files.newOutputStream(partial), deflater)))) {
				out.writeInt(MAGIC);
				out.writeInt(FORMAT);
				chunks(out, region.coarse);
				chunks(out, region.fine);
			}
			Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			deflater.end();
		}
	}

	/** What came from old files is not written: it is read from them again. */
	private static void chunks(DataOutputStream out, AtomicReferenceArray<ChunkData> array) throws IOException {
		ChunkData[] chunks = new ChunkData[256];
		long[] present = new long[4];
		for (int i = 0; i < 256; i++) {
			ChunkData data = array.get(i);
			if (data != null && !data.legacy()) {
				chunks[i] = data;
				present[i >> 6] |= 1L << i;
			}
		}
		for (long bits : present) {
			out.writeLong(bits);
		}
		for (ChunkData data : chunks) {
			if (data != null) {
				SpanCodec.write(out, data);
			}
		}
	}
}
