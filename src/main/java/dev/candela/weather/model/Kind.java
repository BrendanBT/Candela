package dev.candela.weather.model;

/** The cloud families, as the byte the span map stores. */
public final class Kind {
	public static final byte CUMULUS_HUMILIS = 1;
	public static final byte CUMULUS_MEDIOCRIS = 2;
	public static final byte CUMULUS_CONGESTUS = 3;
	public static final byte CUMULONIMBUS = 4;
	public static final byte ANVIL = 5;
	public static final byte STRATUS = 6;
	public static final byte STRATOCUMULUS = 7;
	public static final byte NIMBOSTRATUS = 8;
	public static final byte ALTOSTRATUS = 9;
	public static final byte ALTOCUMULUS = 10;
	public static final byte CIRRUS = 11;
	public static final byte CIRROSTRATUS = 12;
	public static final byte FOG = 13;
	public static final int COUNT = 14;

	private static final String[] NAMES = {"clear", "cumulus humilis", "cumulus mediocris", "cumulus congestus",
			"cumulonimbus", "anvil", "stratus", "stratocumulus", "nimbostratus", "altostratus", "altocumulus", "cirrus",
			"cirrostratus", "fog"};

	private Kind() {
	}

	public static String name(int kind) {
		return NAMES[kind];
	}
}
