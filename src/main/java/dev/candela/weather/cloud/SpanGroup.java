package dev.candela.weather.cloud;

import dev.candela.weather.WindLayer;
import dev.candela.weather.model.Kind;

/** Spans that move and draw together: each follows one wind, so a mesh can slide between two keyframes. */
public enum SpanGroup {
	HIGH(CloudLayer.HIGH, WindLayer.HIGH, 0.3),
	MID(CloudLayer.MID, WindLayer.MID, 1),
	LOW(CloudLayer.LOW, WindLayer.LOW, 1);

	/** Lends the shader its height and its dimming of upper cloud. */
	final CloudLayer layer;
	private final WindLayer wind;
	private final double share;

	SpanGroup(CloudLayer layer, WindLayer wind, double share) {
		this.layer = layer;
		this.wind = wind;
		this.share = share;
	}

	static SpanGroup of(int kind) {
		if (kind == Kind.CIRRUS || kind == Kind.CIRROSTRATUS) return HIGH;
		return kind == Kind.ALTOSTRATUS || kind == Kind.ALTOCUMULUS ? MID : LOW;
	}

	/** How far this group's blocks have drifted at a time, in blocks. */
	double drift(dev.candela.weather.SkyWind model, double time, boolean east) {
		return share * (east ? model.offsetX(wind, time) : model.offsetZ(wind, time));
	}

	WindLayer wind() {
		return wind;
	}

	/** How many cells the sky of this group has moved between two times. */
	int cells(dev.candela.weather.SkyWind model, long from, long to, boolean east, int cell) {
		double moved = east ? model.offsetX(wind, to) - model.offsetX(wind, from) : model.offsetZ(wind, to) - model.offsetZ(wind, from);
		return (int) Math.round(moved * share / cell);
	}
}
