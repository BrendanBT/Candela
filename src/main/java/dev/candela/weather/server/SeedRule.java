package dev.candela.weather.server;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** The weather seed of a dimension, the same for new and old worlds. */
public final class SeedRule {
	private SeedRule() {
	}

	/** First 8 bytes of SHA-256("candela-weather-v1", world seed, dimension id). */
	public static long derive(long worldSeed, String dimension) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			digest.update("candela-weather-v1".getBytes(StandardCharsets.UTF_8));
			digest.update(ByteBuffer.allocate(Long.BYTES).putLong(0, worldSeed));
			digest.update(dimension.getBytes(StandardCharsets.UTF_8));
			long seed = ByteBuffer.wrap(digest.digest()).getLong();
			return seed == 0L ? 1L : seed;
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
