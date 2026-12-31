package dev.candela.weather.cloud;

/**
 * One kind of cloud, as data: where it lives, when it appears and what shape it has. Adding a kind is adding a record to
 * {@link #ALL}; nothing else knows them by name. Lengths are blocks, heights are steps of {@link CloudPattern#STEP} blocks.
 *
 * @param minLevel lowest quality that shows it, 0 (Low) to 3 (Extreme)
 */
public record CloudKind(String name, CloudLayer layer, int minLevel, When when, Shape shape, Body body) {
	/**
	 * Ranges over the weather, soft at the ends; neighbours that share an end add up to one.
	 *
	 * @param gain   times the deck's cover gives the share of sky this kind fills
	 * @param wet    the rain level drives the amount instead of the deck's cover
	 * @param forced cover used when this kind is forced for a test
	 */
	public record When(float typeFrom, float typeTo, float coverFrom, float coverTo, float rainFrom, float rainTo, float gain, boolean wet,
			float forced) {
	}

	/**
	 * @param along  size of one element along the wind
	 * @param across size of one element across it
	 * @param patch  how many elements make a group
	 * @param clump  0..1: how much the groups rule over the single elements
	 * @param ripple spacing of rows across the wind, 0 for none
	 * @param depth  how strong the rows are
	 * @param hook   how far the ends of streaks bend
	 */
	public record Shape(float along, float across, float patch, float clump, float ripple, float depth, float hook) {
	}

	/**
	 * @param bottom  steps above the deck's base
	 * @param thin    steps thick at the edges
	 * @param tall    steps thick in the middle
	 * @param billow  0..1: bulges that widen and narrow with height
	 * @param peaks   size of the patches that rise to {@code tall}, 0 for everywhere
	 * @param anvil   step at which the top spreads out downwind, 0 for none
	 * @param flat    one flat sheet of quads, no sides
	 * @param opacity 0 (faint) to 6 (full)
	 */
	public record Body(int bottom, float thin, float tall, float billow, float peaks, int anvil, boolean flat, int opacity) {
	}

	private static final float ANY = 2;

	public static final CloudKind STRATUS = new CloudKind("stratus", CloudLayer.LOW, 0,
		new When(-ANY, 0.14F, -ANY, ANY, -ANY, ANY, 1, false, 0.9F),
		new Shape(220, 220, 3, 0.7F, 0, 0, 0), new Body(0, 1, 1, 0, 0, 0, false, 6));
	public static final CloudKind STRATOCUMULUS = new CloudKind("stratocumulus", CloudLayer.LOW, 0,
		new When(0.14F, 0.32F, -ANY, ANY, -ANY, ANY, 1, false, 0.55F),
		new Shape(48, 190, 3, 0.4F, 96, 0.2F, 0), new Body(0, 1, 3, 0.3F, 0, 0, false, 6));
	public static final CloudKind CUMULUS = new CloudKind("cumulus", CloudLayer.LOW, 0,
		new When(0.32F, 0.6F, -ANY, ANY, -ANY, ANY, 1, false, 0.3F),
		new Shape(54, 54, 3.1F, 0.5F, 0, 0, 0), new Body(0, 1.5F, 7, 0.4F, 0, 0, false, 6));
	public static final CloudKind CONGESTUS = new CloudKind("congestus", CloudLayer.LOW, 0,
		new When(0.6F, 0.76F, -ANY, ANY, -ANY, ANY, 1, false, 0.35F),
		new Shape(90, 90, 2.5F, 0.5F, 0, 0, 0), new Body(0, 3, 24, 0.7F, 190, 0, false, 6));
	public static final CloudKind CUMULONIMBUS = new CloudKind("cumulonimbus", CloudLayer.LOW, 0,
		new When(0.76F, ANY, -ANY, ANY, -ANY, ANY, 1, false, 0.5F),
		new Shape(140, 140, 3, 0.6F, 0, 0, 0), new Body(0, 5, 58, 0.6F, 430, 50, false, 6));
	/** Ragged scraps under rain. */
	public static final CloudKind SCUD = new CloudKind("scud", CloudLayer.LOW, 2,
		new When(-ANY, ANY, -ANY, ANY, 0.3F, ANY, 0.3F, true, 0.25F),
		new Shape(40, 26, 4, 0.5F, 0, 0, 0), new Body(-3, 1, 1, 0, 0, 0, false, 4));
	public static final CloudKind ALTOCUMULUS = new CloudKind("altocumulus", CloudLayer.MID, 1,
		new When(-ANY, ANY, 0.06F, 0.62F, -ANY, 0.25F, 0.9F, false, 0.4F),
		new Shape(30, 36, 7, 0.45F, 96, 0.3F, 0), new Body(0, 1, 2, 0.3F, 0, 0, false, 5));
	public static final CloudKind ALTOSTRATUS = new CloudKind("altostratus", CloudLayer.MID, 1,
		new When(-ANY, ANY, 0.62F, ANY, -ANY, ANY, 1.3F, false, 1),
		new Shape(600, 450, 3, 0.7F, 0, 0, 0), new Body(0, 1, 1, 0, 0, 0, true, 2));
	public static final CloudKind CIRRUS = new CloudKind("cirrus", CloudLayer.HIGH, 0,
		new When(-ANY, ANY, 0.05F, 0.62F, -ANY, ANY, 0.7F, false, 0.3F),
		new Shape(380, 22, 3, 0.35F, 0, 0, 70), new Body(0, 1, 1, 0, 0, 0, true, 4));
	public static final CloudKind CIRROCUMULUS = new CloudKind("cirrocumulus", CloudLayer.HIGH, 2,
		new When(0.3F, 0.62F, 0.2F, 0.62F, -ANY, ANY, 0.6F, false, 0.4F),
		new Shape(14, 16, 16, 0.8F, 36, 0.45F, 0), new Body(0, 1, 1, 0, 0, 0, true, 3));
	public static final CloudKind CIRROSTRATUS = new CloudKind("cirrostratus", CloudLayer.HIGH, 0,
		new When(-ANY, ANY, 0.62F, ANY, -ANY, ANY, 1.3F, false, 1),
		new Shape(900, 700, 2, 0.7F, 0, 0, 0), new Body(0, 1, 1, 0, 0, 0, true, 1));

	public static final CloudKind[] ALL = {STRATUS, STRATOCUMULUS, CUMULUS, CONGESTUS, CUMULONIMBUS, SCUD, ALTOCUMULUS, ALTOSTRATUS,
		CIRRUS, CIRROCUMULUS, CIRROSTRATUS};

	public static CloudKind named(String name) {
		for (CloudKind kind : ALL) {
			if (kind.name.equals(name)) return kind;
		}
		return null;
	}

	/** How much of this kind the weather asks for: the share of the sky it should fill, 0..1. */
	public float amount(float cover, float type, float rain) {
		float weight = band(type, when.typeFrom, when.typeTo) * band(cover, when.coverFrom, when.coverTo) * band(rain, when.rainFrom, when.rainTo);
		if (weight <= 0) return 0;
		if (when.wet) return Math.clamp(rain * when.gain * weight, 0, 1);
		float share = Math.clamp(cover * when.gain, 0, 1);
		// Two kinds crossing over would leave holes in a closed sky, so each closes it on its own.
		float closed = smooth((share - 0.7F) / 0.25F) * Math.min(1, weight * 4);
		return share * (weight + (1 - weight) * closed);
	}

	private static float band(float value, float from, float to) {
		return smooth((value - from) / 0.08F + 0.5F) * (1 - smooth((value - to) / 0.08F + 0.5F));
	}

	static float smooth(float value) {
		float t = Math.clamp(value, 0, 1);
		return t * t * (3 - 2 * t);
	}
}
