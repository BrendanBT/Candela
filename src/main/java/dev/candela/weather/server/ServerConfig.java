package dev.candela.weather.server;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

/** config/candela-server.properties, for whoever runs the world. */
public final class ServerConfig {
	/** Rain and thunder lengths come from the weather seed, so they can be forecast. */
	public static volatile boolean seededTimers = true;
	/** New dimensions get a random weather seed instead of one derived from the world seed. */
	public static volatile boolean randomSeed = false;

	private ServerConfig() {
	}

	/**
	 * In singleplayer, also opened to LAN, our system decides unless turned off. A dedicated server keeps vanilla's
	 * timing until its owner turns it on.
	 */
	public static boolean seededTimers(boolean dedicated, String configured) {
		return configured == null ? !dedicated : Boolean.parseBoolean(configured.trim());
	}

	static void load(boolean dedicated) {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("candela-server.properties");
		Properties properties = new Properties();
		try {
			boolean exists = Files.exists(file);
			if (exists) {
				try (Reader reader = Files.newBufferedReader(file)) {
					properties.load(reader);
				}
			}
			seededTimers = seededTimers(dedicated, properties.getProperty("seededTimers"));
			randomSeed = Boolean.parseBoolean(properties.getProperty("randomSeed", "false").trim());
			if (!exists) {
				write(file, properties);
			}
		} catch (IOException e) {
			seededTimers = seededTimers(dedicated, null);
			LoggerFactory.getLogger("Candela").warn("Could not read or write {}", file, e);
		}
	}

	private static void write(Path file, Properties properties) throws IOException {
		properties.setProperty("seededTimers", Boolean.toString(seededTimers));
		properties.setProperty("randomSeed", Boolean.toString(randomSeed));
		Files.createDirectories(file.getParent());
		try (Writer writer = Files.newBufferedWriter(file)) {
			properties.store(writer, "Candela server settings");
		}
	}
}
