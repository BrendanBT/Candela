package dev.candela.weather.span;

/** What the air holds at a point. Reused by the caller. */
public final class AirSample {
	public float humidity;
	/** Liquid water of mist and fog, 0..1. */
	public float water;
	/** Rain and snow falling through, 0..1. */
	public float rain;
	public float snow;
	public float dust;
	public float salt;
	/** 0..1 dust of a far desert high overhead, whatever the height asked. */
	public float dustAloft;
	/** Per block; light shafts are as strong as this. */
	public float extinction;
	/** -1 blue of clean air, 0 white of water, 1 brown of dust. */
	public float warmth;
}
