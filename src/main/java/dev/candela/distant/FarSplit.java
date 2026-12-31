package dev.candela.distant;

import dev.candela.distant.mesh.SpanMesher;
import java.nio.ByteBuffer;

/** What a tile's quads are: tops, walls and undersides. For logs and tests. */
record FarSplit(int tops, int walls, int unders) {
	static final FarSplit NONE = new FarSplit(0, 0, 0);

	static FarSplit of(ByteBuffer vertices) {
		int tops = 0;
		int walls = 0;
		int unders = 0;
		for (int at = vertices.position(); at < vertices.limit(); at += SpanMesher.QUAD_BYTES) {
			// The facing of the first corner: up, four sides, down.
			short facing = vertices.getShort(at + 6);
			if (facing == 0) {
				tops++;
			} else if (facing == 5) {
				unders++;
			} else {
				walls++;
			}
		}
		return new FarSplit(tops, walls, unders);
	}
}
