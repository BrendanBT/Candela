package dev.candela.distant.span;

/** A column being built or thinned out. Spans are lowest first and never overlap. */
public final class SpanColumn {
	public long[] spans = new long[64];
	public int count;

	public void add(long span) {
		if (this.count == this.spans.length) {
			this.spans = java.util.Arrays.copyOf(this.spans, this.count * 2);
		}
		this.spans[this.count++] = span;
	}

	/** For columns built from the top down. */
	public void reverse() {
		for (int i = 0, j = this.count - 1; i < j; i++, j--) {
			long swap = this.spans[i];
			this.spans[i] = this.spans[j];
			this.spans[j] = swap;
		}
	}

	/** Merges neighbouring spans until at most this many are left: the thinnest gap first, then the thinnest pair. */
	public void cap(int most) {
		while (this.count > most) {
			int best = 0;
			long cost = Long.MAX_VALUE;
			for (int i = 0; i + 1 < this.count; i++) {
				long low = this.spans[i];
				long high = this.spans[i + 1];
				long here = (long) (Span.bottom(high) - Span.top(low)) << 16 | Span.top(high) - Span.bottom(low);
				if (here < cost) {
					cost = here;
					best = i;
				}
			}
			this.spans[best] = Span.withBottom(this.spans[best + 1], Span.bottom(this.spans[best]));
			System.arraycopy(this.spans, best + 2, this.spans, best + 1, this.count - best - 2);
			this.count--;
		}
	}
}
