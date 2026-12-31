package dev.candela.weather.span;

import dev.candela.weather.model.Kind;
import dev.candela.weather.model.Moment;

/**
 * The simulated sky: three frames, of which two are read while the third is built. {@link #advance} runs on the worker,
 * once every {@value #INTERVAL} ticks; the readers may run on another thread.
 */
public final class SimulatedSource implements WeatherSource {
	public static final int INTERVAL = 100;

	private final SpanBuilder builder;
	private SkyFrame spare;
	private long paused;
	private volatile Pair pair;

	private record Pair(SkyFrame from, SkyFrame to) {
	}

	public SimulatedSource(SpanBuilder builder) {
		this.builder = builder;
		spare = builder.newFrame();
	}

	/** See {@link SpanBuilder#between}; the time paused is told by {@link #takePaused}. */
	void between(Runnable pause) {
		builder.between(pause);
	}

	/** Nanoseconds the builds since the last call spent paused. */
	long takePaused() {
		long spent = paused;
		paused = 0;
		return spent;
	}

	/** Builds the keyframe one interval ahead of this moment. The first call builds the present one too. */
	public void advance(Moment now, double x, double z) {
		Pair old = pair;
		SkyFrame from;
		if (old == null) {
			from = builder.newFrame();
			builder.build(from, now, x, z);
			paused += builder.pausedNanos();
		} else {
			from = old.to;
		}
		SkyFrame to = spare;
		builder.build(to, new Moment(now.gameTime() + INTERVAL, now.dayTime() + INTERVAL, now.rain(), now.thunder()), x, z);
		paused += builder.pausedNanos();
		spare = old == null ? builder.newFrame() : old.from;
		pair = new Pair(from, to);
	}

	/** The two span maps being blended. A map stays untouched for at least one interval after it is last handed out. */
	public record Keys(SpanMap from, SpanMap to) {
	}

	/** Null before the first build. */
	public Keys keys() {
		Pair current = pair;
		return current == null ? null : new Keys(current.from.spans(), current.to.spans());
	}

	/** The newer keyframe, or null before the first build. */
	public SkyFrame latest() {
		Pair current = pair;
		return current == null ? null : current.to;
	}

	@Override
	public float cover(double x, double z, double time) {
		Pair current = pair;
		if (current == null) return 0;
		float a = cover(current.from.spans(), x, z);
		return a + (cover(current.to.spans(), x, z) - a) * weight(current, time);
	}

	@Override
	public float rain(double x, double z, double time) {
		Pair current = pair;
		if (current == null) return 0;
		float a = rain(current.from.spans(), x, z);
		return a + (rain(current.to.spans(), x, z) - a) * weight(current, time);
	}

	@Override
	public boolean air(double x, double y, double z, double time, AirSample out) {
		Pair current = pair;
		if (current == null) return false;
		(weight(current, time) < 0.5F ? current.from : current.to).air().sample(x, y, z, out);
		return true;
	}

	private static float weight(Pair pair, double time) {
		double from = pair.from.spans().time(), to = pair.to.spans().time();
		return to <= from ? 1 : (float) Math.clamp((time - from) / (to - from), 0, 1);
	}

	private static float cover(SpanMap map, double x, double z) {
		int cell = map.cell(x, z);
		float most = 0;
		for (int span = 0; cell >= 0 && span < map.count(cell); span++) {
			if (map.kind(cell, span) != Kind.FOG) most = Math.max(most, map.density(cell, span));
		}
		return most;
	}

	private static float rain(SpanMap map, double x, double z) {
		int cell = map.cell(x, z);
		return cell < 0 ? 0 : map.rain(cell);
	}
}
