package dev.candela;

/** Who rebuilds the full size picture. The bits are those of native/bridge.cpp. */
public enum UpscaleMethod {
	BUILT_IN(0),
	DLSS(1),
	FSR(4),
	XESS(8);

	public final int bit;

	UpscaleMethod(int bit) {
		this.bit = bit;
	}
}
