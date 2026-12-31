package dev.candela.debug;

import dev.candela.Feature;
import dev.candela.Health;
import dev.candela.Settings;
import dev.candela.particle.base.ElementCost;
import dev.candela.render.water.SeaState;
import dev.candela.rt.RayTracer;
import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherCosts;
import dev.candela.weather.cloud.SpanClouds;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.local.DebugWind;
import dev.candela.weather.local.WindFrame;
import dev.candela.weather.local.LocalWind;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.Large;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Sea;
import dev.candela.weather.server.RainGrid;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** The debug screen: the weather here in plain words, clear of the chat and the hotbar. */
public final class DebugText {
	private static final int WHITE = 0xFFFFFFFF, HEAD = 0xFFFFE070, RED = 0xFFFF5555;
	private static final String[] COMPASS = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
	private static final String[] FRONTS = {"", "warm", "cold", "occluded"};

	/** A row on screen, in GUI pixels. */
	public record Drawn(String text, int x0, int y0, int x1, int y1) {
	}

	/** Rank 0 is never dropped, then the highest rank goes first. A no-break space holds two pieces on one row. */
	private record Line(String text, int color, int rank, boolean head) {
	}

	private record Row(String text, int color) {
	}

	/** What the wrapped rows were made from. */
	private record Shape(List<Line> lines, int guiScale, int x0, int y0, int x1, int y1, boolean bottomRight) {
	}

	private static List<Line> lines = List.of();
	/** The worker's own. */
	private static String[] outlook = new String[0];
	private static long outlookAt;
	private static int outlookGeneration;
	/** What the worker last read. */
	private static volatile List<Line> weather = List.of();
	private static volatile boolean busy, failed;
	/** Goes up when what was read no longer holds. */
	private static volatile int generation;
	private static @Nullable ClientLevel seen;
	private static boolean enabled;

	private static @Nullable Shape shape;
	private static List<Row> rows = List.of();
	private static float scale, left, top;
	private static int width, height;
	private static List<Drawn> placed = List.of(), drawn = List.of();
	private static int @Nullable [] bounds, panel;

	private DebugText() {
	}

	/** Where a wind of this velocity comes from, and its speed. */
	static String wind(double east, double south) {
		return String.format(Locale.ROOT, "%.1f\u00a0blocks/s from\u00a0%s", Math.hypot(east, south),
			COMPASS[Math.floorMod((int) Math.round(Math.atan2(-south, -east) / (Math.PI / 4)), 8)]);
	}

	/** The lines on screen, for the tests. */
	public static List<String> text() {
		return lines.stream().map(line -> plain(line.text())).toList();
	}

	/** The rows of the last frame, for the tests. */
	public static List<Drawn> drawn() {
		return drawn;
	}

	/** The panel of the last frame as x0, y0, x1, y1, for the tests. */
	public static int @Nullable [] panel() {
		return panel;
	}

	static void hide() {
		drawn = List.of();
		panel = null;
	}

	/** The screen was just turned on, or the world or the switch changed: nothing read before is shown. */
	static void opened() {
		generation++;
		weather = List.of();
	}

	static boolean stale() {
		return Settings.enabled != enabled;
	}

	private static String plain(String text) {
		return text.replace('\u00a0', ' ');
	}

	private static void add(List<Line> to, int rank, String text, Object... values) {
		to.add(new Line(String.format(Locale.ROOT, text, values), WHITE, rank, false));
	}

	private static void head(List<Line> to, String text) {
		to.add(new Line(text, HEAD, 0, true));
	}

	/** The cheap lines on the client thread; the weather's own are read by the worker. */
	static void refresh() {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null || client.player == null) return;
		if (client.level != seen || Settings.enabled != enabled) {
			seen = client.level;
			enabled = Settings.enabled;
			opened();
		}
		lines = enabled ? on(client) : off(client);
	}

	private static List<Line> off(Minecraft client) {
		List<Line> made = new ArrayList<>();
		made.add(new Line("Candela is off: the game's own weather is shown", HEAD, 0, false));
		if (client.level.dimension() != Level.OVERWORLD) {
			add(made, 0, "No weather in this dimension.");
		} else {
			add(made, 0, "Rain %.2f, thunder %.2f (0\u00a0to\u00a01)", client.level.getRainLevel(1), client.level.getThunderLevel(1));
			add(made, 0, "Biome: %s", land(client.level, client.player.blockPosition()));
		}
		return made;
	}

	private static List<Line> on(Minecraft client) {
		List<Line> made = new ArrayList<>();
		if (client.level.dimension() != Level.OVERWORLD) {
			head(made, "Weather here");
			add(made, 0, "No weather in this dimension.");
		} else if (LocalWeather.wind() == null || !LocalWeather.climateReady()) {
			weather = List.of();
			head(made, "Weather here");
			add(made, 0, "Reading the land...");
		} else {
			if (!busy) ask(client);
			made.addAll(weather);
		}
		head(made, "Speed");
		if (SpanClouds.active()) {
			int keyframes = KeyframeRate.perMinute();
			add(made, 6, "Cloud keyframes a minute: %s",
				keyframes < 0 ? "counting" : keyframes + (KeyframeRate.soFar() ? " (so\u00a0far)" : ""));
			add(made, 7, "Cloud mesh %.1f\u00a0ms", SpanClouds.meshMilliseconds());
		}
		int fps = Math.max(1, client.getFps());
		add(made, 13, "Frame %.1f\u00a0ms (%d\u00a0fps)", 1000.0 / fps, fps);
		double cost = 0;
		for (WeatherCosts.Part part : WeatherCosts.Part.values()) {
			if (!part.worker) cost += WeatherCosts.recent(part) / 1e8;
		}
		add(made, 14, "Weather tick %.2f\u00a0ms", cost);
		head(made, "Settings");
		made.add(lighting());
		add(made, 18, "Weather %s, clouds %s", name(Feature.WEATHER.get()), name(Feature.CLOUDS.get()));
		add(made, 19, "Local weather %s", Settings.localWeather ? "on" : "off");
		add(made, 20, "Particles: %s", Settings.ELEMENTS.stream()
			.map(id -> String.format(Locale.ROOT, "%s\u00a0%d\u00a0/\u00a0%.2f", id, ElementCost.quads(id), ElementCost.gpu(id))).collect(Collectors.joining(", ")));
		if (LocalWind.active()) {
			add(made, 8, "Wind: blue 0, cyan 3, green 6, yellow 9, red 13+ blocks/s");
			add(made, 8, "Arrows: wind a thing gets. Grey dot: none%s", AtmosphereFeed.wanted() ? "" : "\u00a0(seed\u00a0wind, no\u00a0mountains)");
		}
		return made;
	}

	private static String land(ClientLevel level, BlockPos pos) {
		return level.getBiome(pos).unwrapKey().map(key -> key.identifier().getPath().replace('_', ' ')).orElse("not known");
	}

	/** Has the worker read the weather at the player. */
	private static void ask(Minecraft client) {
		busy = true;
		int asked = generation;
		ClientLevel level = client.level;
		BlockPos pos = client.player.blockPosition();
		double x = client.player.getX(), z = client.player.getZ();
		long now = level.getGameTime(), day = level.getOverworldClockTime();
		String land = land(level, pos);
		var climate = LocalWeather.climate();
		DebugWind ground = DebugWind.now();
		double[] air = WindFrame.felt();
		Vec3 eye = client.gameRenderer.mainCamera().position();
		float[] node = SeaState.node(eye.x, eye.z);
		Reader.run(() -> {
			try {
				List<Line> read = new ArrayList<>();
				head(read, "Weather here");
				ColumnBuilder builder = DecidedFeed.builder();
				Column column = new Column();
				Large large = null;
				if (builder == null) {
					add(read, 0, "Temperature, humidity, pressure, cloud, rain: not known");
					add(read, 0, "(Candela does not decide the weather here)");
				} else {
					builder.fill(column, new Moment(now, day, 0, 0), x, z);
					large = new Large(RainGrid.INSTANCE.wind()).at(RainGrid.INSTANCE.clock(now), x, z);
					here(read, column, large);
				}
				add(read, 16, "Biome: %s", land);
				add(read, 17, "Warmth %.2f, downfall %.2f", climate.temperature(x, z), climate.downfall(x, z));
				if (large != null) {
					front(read, large, asked);
					winds(read, column, ground, air, x, z);
				} else {
					head(read, "Wind");
				}
				sea(read, node, climate, eye.x, eye.z);
				if (level == seen && asked == generation) weather = read;
			} finally {
				busy = false;
			}
		}, () -> failed = true);
	}

	private static void here(List<Line> read, Column column, Large large) {
		add(read, 2, "Temperature %.1f\u00a0C", column.temperature[Column.SURFACE]);
		add(read, 10, "Dew point %.1f\u00a0C", column.dewPoint[Column.SURFACE]);
		add(read, 3, "Rain %.2f, thunder %.2f (0\u00a0to\u00a01)", column.fall, column.thunder);
		add(read, 8, "Pressure %+.2f (-2\u00a0to\u00a0+2), %s", large.p,
			Math.abs(large.change) < 0.01 ? "steady" : large.change > 0 ? "rising" : "falling");
		double motion = column.motion[1];
		add(read, 8, "Motion 700 %.1f\u00a0km (%s)", motion,
			Math.abs(motion) < 0.05 ? "level" : motion > 0 ? "lifted" : "sinking");
		add(read, 9, "Cloud low %.0f\u00a0%%, mid %.0f\u00a0%%, high %.0f\u00a0%%",
			100 * column.lowCover, 100 * column.middleCover, 100 * column.highCover);
	}

	/** On the worker. */
	private static void front(List<Line> read, Large large, int asked) {
		head(read, "Front and rain");
		long away = Math.round(Math.abs(large.frontDistance));
		if (large.front == Large.NONE) add(read, 1, "No front near");
		else if (large.frontDistance > 0) add(read, 1, "Next front: %s, %d\u00a0blocks away", FRONTS[large.front], away);
		else add(read, 1, "Last front: %s, now %d\u00a0blocks away", FRONTS[large.front], away);
		// The outlook runs two days ahead, so it is asked for now and then only.
		if (outlook.length < 3 || outlookGeneration != asked || System.nanoTime() - outlookAt > 5_000_000_000L) {
			outlook = DecidedFeed.report();
			outlookAt = System.nanoTime();
			outlookGeneration = asked;
		}
		if (outlook.length > 2) {
			String[] parts = outlook[2].split("\\. ", 2);
			if (parts.length > 1) {
				add(read, 5, "%s", parts[1].replace(", next dry now", "").replace("Next wet spell now, next", "Wet now, next")
					.replaceAll("(\\d+) (min|days)", "$1\u00a0$2"));
			}
		}
	}

	/** {@code air} is the ground wind before the land. */
	private static void winds(List<Line> read, Column column, @Nullable DebugWind ground, double @Nullable [] air, double x, double z) {
		head(read, "Wind");
		if (ground != null) {
			double[] here = new double[2];
			ground.ground(null, 0, x, z, here);
			add(read, 4, "Moving things: %s", wind(here[0], here[1]));
		}
		if (air != null) add(read, 11, "Ground air: %s", wind(air[0], air[1]));
		add(read, 12, "Cloud height: %s", wind(column.windX[Column.CAP], column.windZ[Column.CAP]));
	}

	private static void sea(List<Line> read, float[] node, ClimateSnapshot land, double x, double z) {
		double[] wind = waves(node, 0), swell = waves(node, Sea.SWELL);
		add(read, 9, "Sea: wind %.2f\u00a0m %.1f\u00a0s to\u00a0%d | swell %.2f\u00a0m %.1f\u00a0s to\u00a0%d | U\u00a0%.1f"
			+ " | fetch\u00a0%.0f | here\u00a0%.2f", wind[0], Sea.period(wind[0]), Math.floorMod(Math.round(wind[1]), 360), swell[0],
			node[Sea.PERIOD], Math.floorMod(Math.round(swell[1]), 360), node[Sea.SPEED],
			SeaState.fetch(land, x, z, Math.cos(Math.toRadians(wind[1])), Math.sin(Math.toRadians(wind[1]))),
			Math.sqrt(wind[0] * wind[0] + swell[0] * swell[0]));
	}

	/** Height in blocks of the eight energies from {@code first}, and the degrees from +X they travel towards. */
	private static double[] waves(float[] node, int first) {
		double all = 0, east = 0, south = 0;
		for (int i = 0; i < Sea.HEADINGS; i++) {
			double energy = node[first + i];
			all += energy;
			east += energy * Math.cos(i * Math.PI / 4);
			south += energy * Math.sin(i * Math.PI / 4);
		}
		return new double[] {Math.sqrt(all), Math.toDegrees(Math.atan2(south, east))};
	}

	private static String name(Enum<?> value) {
		return value.name().toLowerCase(Locale.ROOT);
	}

	private static Line lighting() {
		boolean path = Feature.PATH_TRACING.selected() != dev.candela.Quality.OFF;
		boolean rays = path;
		for (Feature feature : new Feature[] {Feature.RT_SHADOWS, Feature.RT_AO, Feature.RT_GI, Feature.RT_LIGHTS, Feature.RT_REFLECTIONS,
				Feature.PT_LIGHTS}) {
			rays |= feature.selected() != dev.candela.Quality.OFF;
		}
		String wanted = path ? "path tracing" : rays ? "ray tracing" : "raster";
		if (Health.broken()) return new Line("Lighting: OFF, " + wanted + " failed to load", RED, 0, false);
		if (rays && !RayTracer.supported()) return new Line("Lighting: raster, " + wanted + " failed to load", RED, 0, false);
		return new Line("Lighting: " + wanted, WHITE, 15, false);
	}

	/** Splits at spaces only, so that what a no-break space holds stays whole. */
	private static void split(List<Row> to, Line line, int widest, ToIntFunction<String> measure) {
		String row = null;
		for (String word : line.text().split(" ")) {
			String longer = row == null ? word : row + " " + word;
			if (row != null && measure.applyAsInt(plain(longer)) > widest) {
				to.add(new Row(plain(row), line.color()));
				longer = word;
			}
			row = longer;
		}
		if (row != null) to.add(new Row(plain(row), line.color()));
	}

	/** The rows of the lines; a heading with nothing under it is left out. */
	private static List<Row> wrap(List<Line> from, int widest, ToIntFunction<String> measure) {
		List<Row> made = new ArrayList<>();
		Line heading = null;
		for (Line line : from) {
			if (line.head()) {
				heading = line;
				continue;
			}
			if (heading != null) split(made, heading, widest, measure);
			heading = null;
			split(made, line, widest, measure);
		}
		return made;
	}

	/** The rows with the least needed lines left out until no more than {@code most} remain. */
	private static List<Row> fit(List<Line> from, int widest, int most, ToIntFunction<String> measure) {
		List<Line> kept = new ArrayList<>(from);
		List<Row> made = wrap(kept, widest, measure);
		while (made.size() > most) {
			Line worst = null;
			for (Line line : kept) {
				if (line.rank() > (worst == null ? 0 : worst.rank())) worst = line;
			}
			if (worst == null) return made.subList(0, Math.max(0, most));
			kept.remove(worst);
			made = wrap(kept, widest, measure);
		}
		return made;
	}

	/** Left of {@code right}: right of the chat and the hotbar, or top left where there is no room there. */
	static void draw(GuiGraphicsExtractor graphics, int right) {
		if (failed) {
			List<Line> told = new ArrayList<>(lines);
			add(told, 0, "The weather could not be read (see the log).");
			lines = told;
			failed = false;
		}
		if (lines.isEmpty()) return;
		Minecraft client = Minecraft.getInstance();
		Font font = client.font;
		Shape now = shape(client, graphics.guiWidth(), graphics.guiHeight(), right);
		if (now == null) return;
		if (!now.equals(shape)) lay(now, font);
		if (rows.isEmpty()) return;
		drawn = placed;
		panel = bounds;
		graphics.pose().pushMatrix();
		graphics.pose().translate(left, top);
		graphics.pose().scale(scale, scale);
		graphics.fill(0, 0, width, height, 0xB0101418);
		for (int i = 0; i < rows.size(); i++) {
			graphics.text(font, rows.get(i).text(), 4, 3 + 10 * i, rows.get(i).color(), true);
		}
		graphics.pose().popMatrix();
	}

	/** The box the panel may fill; null where there is none worth drawing in. */
	private static @Nullable Shape shape(Minecraft client, int w, int h, int right) {
		Options options = client.options;
		double chat = options.chatScale().get();
		int chatRight = chat <= 0 ? 0 : (int) Math.ceil((Math.ceil(ChatComponent.getWidth(options.chatWidth().get()) / chat) + 12) * chat);
		int x0 = Math.max(chatRight + 4, w / 2 + 96), x1 = Math.min(w - 4, right), y0 = 4, y1 = h - 62;
		boolean bottomRight = x1 - x0 >= 90;
		if (!bottomRight) {
			boolean focused = client.gui.screen() instanceof ChatScreen;
			double lines = focused ? options.chatHeightFocused().get() : options.chatHeightUnfocused().get();
			x0 = 4;
			x1 = Math.min(right, w / 2 - 96);
			y1 = h - 44 - (int) Math.ceil(ChatComponent.getHeight(lines) * chat);
		}
		if (x1 - x0 < 40 || y1 - y0 < 30) return null;
		return new Shape(lines, client.getWindow().getGuiScale(), x0, y0, x1, y1, bottomRight);
	}

	/** Takes the largest text, in whole screen pixels, that suits the box, and places the rows. */
	private static void lay(Shape box, Font font) {
		shape = box;
		int g = box.guiScale(), least = Math.min(g, Math.max(2, (2 * g + 2) / 3));
		int k = g;
		double s;
		int widest, most;
		while (true) {
			s = k / (double) g;
			widest = Math.min(200, (int) ((box.x1() - box.x0()) / s) - 8);
			most = (int) (((box.y1() - box.y0()) / s - 4) / 10);
			if (k <= least || (box.x1() - box.x0()) / s >= 158 && wrap(box.lines(), widest, font::width).size() <= most) break;
			k--;
		}
		rows = fit(box.lines(), widest, most, font::width);
		width = 0;
		for (Row row : rows) width = Math.max(width, font.width(row.text()));
		width += 8;
		height = rows.size() * 10 + 4;
		double x = box.bottomRight() ? box.x1() - width * s : box.x0();
		double y = box.bottomRight() ? box.y1() - height * s : box.y0();
		scale = (float) s;
		left = (float) x;
		top = (float) y;
		bounds = new int[] {floor(x), floor(y), ceil(x + width * s), ceil(y + height * s)};
		List<Drawn> made = new ArrayList<>();
		for (int i = 0; i < rows.size(); i++) {
			String text = rows.get(i).text();
			double rowTop = y + (3 + 10 * i) * s;
			made.add(new Drawn(text, floor(x + 4 * s), floor(rowTop), ceil(x + (4 + font.width(text)) * s), ceil(rowTop + font.lineHeight * s)));
		}
		placed = List.copyOf(made);
	}

	private static int floor(double pixel) {
		return (int) Math.floor(pixel + 1e-6);
	}

	private static int ceil(double pixel) {
		return (int) Math.ceil(pixel - 1e-6);
	}
}
