package dev.candela.distant.span;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** Chunk data as written in files of format 5. */
public final class SpanCodec {
	private SpanCodec() {
	}

	public static void write(DataOutput out, ChunkData data) throws IOException {
		out.writeByte(data.palette().length - 1);
		for (int i = 1; i < data.palette().length; i++) {
			int color = data.palette()[i];
			out.writeByte(color >> 16);
			out.writeByte(color >> 8);
			out.writeByte(color);
		}
		for (int column = 0; column < data.columns(); column++) {
			out.writeByte(data.count(column));
		}
		out.write(data.plants());
		for (long span : data.spans()) {
			out.writeLong(span);
		}
	}

	public static ChunkData read(DataInput in, int columns) throws IOException {
		int[] palette = new int[in.readUnsignedByte() + 1];
		for (int i = 1; i < palette.length; i++) {
			palette[i] = in.readUnsignedByte() << 16 | in.readUnsignedByte() << 8 | in.readUnsignedByte();
		}
		char[] start = new char[columns + 1];
		for (int column = 0; column < columns; column++) {
			start[column + 1] = (char) (start[column] + in.readUnsignedByte());
		}
		byte[] plants = new byte[columns];
		in.readFully(plants);
		long[] spans = new long[start[columns]];
		for (int i = 0; i < spans.length; i++) {
			spans[i] = in.readLong();
			if (Span.side(spans[i]) >= palette.length || (spans[i] >>> 48 & 15) >= Material.VALUES.length) {
				throw new IOException("Broken span");
			}
		}
		return new ChunkData(start, spans, palette, plants, false);
	}
}
