package dev.candela.weather.span;

/** One keyframe: the clouds and fog, and the content of the air. */
public record SkyFrame(SpanMap spans, AirField air) {
}
