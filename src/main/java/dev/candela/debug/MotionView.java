package dev.candela.debug;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import dev.candela.Candela;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.cloud.SpanSky;
import dev.candela.weather.feed.DecidedFeed;
import dev.candela.weather.local.DebugWind;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.GroundWind;
import dev.candela.weather.model.Large;
import dev.candela.weather.model.Moment;
import dev.candela.weather.server.RainGrid;
import dev.candela.weather.span.SpanMap;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.Steering;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * The simulated air as moving streaks over a map, north up, the player in the middle. The air is read on a coarse grid,
 * a little each frame, and the streaks and the picture move thirty times a second.
 */
public final class MotionView {
	private static final int SIZE = 320, NODES = 25, TRACERS = 2200;
	/** Blocks across, and how much faster than real the air is shown: near, far. */
	private static final double[] SPAN = {1024, 8192};
	private static final double[] FASTER = {15, 100};
	private static final Identifier ID = Candela.id("weather_motion");
	/** Time between picture updates, and between reads of the air. */
	private static final long STEP = 33_000_000, AGAIN = 500_000_000;
	/** Values at each node. */
	private static final int U = 0, V = 1, BACK = 2, COVER = 3, RAIN = 4, THUNDER = 5, FRONT_AT = 6, FRONT = 7, VALUES = 8;

	private static final class Grid {
		final float[][] at = new float[NODES * NODES][VALUES];
		final int[] back = new int[SIZE * SIZE];
		double west, north, span, centreX, centreZ;
	}

	private static volatile int mode;
	/** Counts up when what is being read is no longer wanted. */
	private static volatile int generation;
	private static volatile @Nullable Grid shown;
	private static volatile boolean busy, failed, known;
	private static @Nullable TextureResources texture;
	private static @Nullable ClientLevel seen;
	private static long asked;
	private static boolean begun;
	private static final double[] x = new double[TRACERS], z = new double[TRACERS];
	private static final float[] life = new float[TRACERS];
	private static float[] trail = new float[SIZE * SIZE], spare = new float[SIZE * SIZE];
	private static int[] tint = new int[SIZE * SIZE], spareTint = new int[SIZE * SIZE];
	private static final Random random = new Random(1);
	private static double centreX, centreZ;
	private static long stepped;
	/** The worker's own. */
	private static @Nullable GroundWind flow;

	private MotionView() {
	}

	/** 0 off, 1 near, 2 far. */
	public static int mode() {
		return mode;
	}

	static void next() {
		int to = (mode + 1) % 3;
		clear();
		mode = to;
	}

	static void clear() {
		mode = 0;
		forget();
		if (texture != null) {
			Minecraft.getInstance().getTextureManager().release(ID);
			texture.close();
			texture = null;
		}
	}

	private static void forget() {
		generation++;
		shown = null;
		known = false;
		begun = false;
		stepped = asked = 0;
	}

	/** The east and south blocks a second the streaks follow at a place, for the tests; null before the air is read. */
	public static double @Nullable [] velocity(double atX, double atZ) {
		Grid grid = shown;
		return grid == null ? null : new double[] {value(grid, atX, atZ, U), value(grid, atX, atZ, V)};
	}

	/** Tracer positions, x then z, for the tests. */
	public static double[][] tracers() {
		return new double[][] {x.clone(), z.clone()};
	}

	private static double value(Grid grid, double atX, double atZ, int what) {
		double gx = Math.clamp((atX - grid.west) / grid.span * (NODES - 1), 0, NODES - 1.001);
		double gz = Math.clamp((atZ - grid.north) / grid.span * (NODES - 1), 0, NODES - 1.001);
		int i = (int) gx, j = (int) gz, at = j * NODES + i;
		double fx = gx - i, fz = gz - j;
		double top = grid.at[at][what] + (grid.at[at + 1][what] - grid.at[at][what]) * fx;
		double bottom = grid.at[at + NODES][what] + (grid.at[at + NODES + 1][what] - grid.at[at + NODES][what]) * fx;
		return top + (bottom - top) * fz;
	}

	/** Takes what only the client thread may, and hands the reading of a whole grid to the worker. */
	private static void ask(Minecraft client) {
		if (busy || shown != null && System.nanoTime() - asked < AGAIN) return;
		int kind = mode, job = generation;
		double px = client.player.getX(), pz = client.player.getZ();
		long now = client.level.getGameTime(), day = client.level.getOverworldClockTime();
		DebugWind ground = DebugWind.now();
		SpanMap clouds = kind == 2 ? null : SpanSky.latest();
		SkyWind carry = LocalWeather.wind();
		Steering steering = DecidedFeed.told(client.level) && carry instanceof Steering simulated ? simulated : null;
		long clock = DecidedFeed.clock(client.level);
		double carriedX = 0, carriedZ = 0;
		if (clouds != null && carry != null) {
			carriedX = carry.offsetX(WindLayer.LOW, now) - carry.offsetX(WindLayer.LOW, clouds.time());
			carriedZ = carry.offsetZ(WindLayer.LOW, now) - carry.offsetZ(WindLayer.LOW, clouds.time());
		}
		double[] carried = {carriedX, carriedZ};
		busy = true;
		asked = System.nanoTime();
		Reader.run(() -> {
			try {
				Grid grid = read(kind, job, px, pz, now, day, ground, steering, clock);
				if (grid == null) return;
				paint(grid, kind, clouds, carried[0], carried[1]);
				if (job == generation) shown = grid;
			} finally {
				busy = false;
			}
		}, () -> failed = true);
	}

	/** On the worker; null where Candela does not decide, or once the grid is no longer wanted. */
	private static @Nullable Grid read(int kind, int job, double px, double pz, long now, long day, @Nullable DebugWind ground,
			@Nullable Steering steering, long clock) {
		ColumnBuilder builder = DecidedFeed.builder();
		if (job != generation) return null;
		known = builder != null;
		if (builder == null || ground == null) return null;
		boolean far = kind == 2;
		if (steering != null && (flow == null || !flow.of(steering))) flow = new GroundWind(steering);
		Large large = new Large(RainGrid.INSTANCE.wind());
		Column column = new Column();
		double[] wind = new double[2];
		Grid grid = new Grid();
		grid.span = SPAN[kind - 1];
		grid.centreX = px;
		grid.centreZ = pz;
		grid.west = px - grid.span / 2;
		grid.north = pz - grid.span / 2;
		for (int next = 0; next < NODES * NODES; next++) {
			if (job != generation) return null;
			double atX = grid.west + grid.span * (next % NODES) / (NODES - 1);
			double atZ = grid.north + grid.span * (next / NODES) / (NODES - 1);
			float[] node = grid.at[next];
			builder.fill(column, new Moment(now, day, 0, 0), atX, atZ);
			if (far) {
				large.at(RainGrid.INSTANCE.clock(now), atX, atZ);
				wind[0] = column.windX[Column.CAP];
				wind[1] = column.windZ[Column.CAP];
				node[BACK] = (float) large.p;
				node[FRONT] = large.front;
				node[FRONT_AT] = large.front == Large.NONE ? 0 : (float) large.frontDistance;
			} else {
				ground.ground(steering == null ? null : flow, clock, atX, atZ, wind);
				node[BACK] = (float) column.temperature[Column.SURFACE];
			}
			node[U] = (float) wind[0];
			node[V] = (float) wind[1];
			node[COVER] = (float) (1 - (1 - column.lowCover) * (1 - column.middleCover) * (1 - column.highCover));
			node[RAIN] = (float) column.fall;
			node[THUNDER] = (float) column.thunder;
		}
		return grid;
	}

	private static int mix(int a, int b, double share) {
		int s = (int) (256 * Math.clamp(share, 0, 1));
		int rb = ((a & 0xFF00FF) * (256 - s) + (b & 0xFF00FF) * s >>> 8) & 0xFF00FF;
		int g = ((a & 0x00FF00) * (256 - s) + (b & 0x00FF00) * s >>> 8) & 0x00FF00;
		return 0xFF000000 | rb | g;
	}

	static int speedColour(double speed) {
		if (speed < 3) return mix(0x80A0FF, 0x60F0F0, speed / 3);
		if (speed < 6) return mix(0x60F0F0, 0x90FF60, (speed - 3) / 3);
		if (speed < 9) return mix(0x90FF60, 0xFFE040, (speed - 6) / 3);
		return mix(0xFFE040, 0xFF5040, (speed - 9) / 4);
	}

	/** Temperature or pressure, then faint cloud, rain and storm, and fronts over them. On the worker. */
	private static void paint(Grid grid, int kind, @Nullable SpanMap clouds, double carriedX, double carriedZ) {
		boolean far = kind == 2;
		double pixel = SPAN[kind - 1] / SIZE;
		for (int row = 0; row < SIZE; row++) {
			double atZ = grid.centreZ + (row - SIZE / 2) * pixel;
			for (int col = 0; col < SIZE; col++) {
				double atX = grid.centreX + (col - SIZE / 2) * pixel;
				double base = value(grid, atX, atZ, BACK);
				int colour;
				if (far) {
					colour = base < 0 ? mix(0x30343C, 0x402868, -base / 1.5) : mix(0x30343C, 0x705028, base / 1.5);
					// A line every quarter of pressure.
					if (Math.floor(base * 4) != Math.floor(value(grid, atX + pixel, atZ, BACK) * 4)
							|| Math.floor(base * 4) != Math.floor(value(grid, atX, atZ + pixel, BACK) * 4)) colour = mix(colour, 0xA0A0A0, 0.45);
				} else {
					colour = base < 12 ? mix(0x203858, 0x2C3830, (base + 8) / 20) : mix(0x2C3830, 0x583020, (base - 12) / 22);
				}
				double cover = value(grid, atX, atZ, COVER), rain = value(grid, atX, atZ, RAIN);
				int cell = clouds == null ? -1 : clouds.cell(atX - carriedX, atZ - carriedZ);
				if (cell >= 0) {
					// Close by, the clouds that are drawn.
					cover = clouds.count(cell) > 0 ? 0.85 : 0;
					rain = Math.max(rain, clouds.rain(cell));
				}
				colour = mix(colour, 0xD8DCE4, 0.2 * cover);
				if (rain > 0.02) colour = mix(colour, 0x2860D0, 0.25 * Math.min(1, rain));
				// A storm is outlined, with hardly any wash, so the streaks stay clear.
				boolean storm = value(grid, atX, atZ, THUNDER) > 0.1;
				if (storm) colour = mix(colour, 0x9030A0, 0.12);
				if (storm != value(grid, atX + 2 * pixel, atZ, THUNDER) > 0.1 || storm != value(grid, atX, atZ + 2 * pixel, THUNDER) > 0.1) {
					colour = 0xFFE060E0;
				}
				if (far) colour = front(grid, atX, atZ, pixel, colour);
				grid.back[row * SIZE + col] = colour;
			}
		}
	}

	/** A front lies where the distance to it passes through nothing. */
	private static int front(Grid grid, double atX, double atZ, double pixel, int colour) {
		double gx = (atX - grid.west) / grid.span * (NODES - 1), gz = (atZ - grid.north) / grid.span * (NODES - 1);
		if (gx < 0 || gz < 0 || gx >= NODES - 1 || gz >= NODES - 1) return colour;
		int at = (int) gz * NODES + (int) gx;
		float kind = grid.at[at][FRONT];
		if (kind == 0 || grid.at[at + 1][FRONT] != kind || grid.at[at + NODES][FRONT] != kind || grid.at[at + NODES + 1][FRONT] != kind) return colour;
		double here = value(grid, atX, atZ, FRONT_AT);
		double slope = Math.hypot(value(grid, atX + pixel, atZ, FRONT_AT) - here, value(grid, atX, atZ + pixel, FRONT_AT) - here);
		// A jump from one front to the next is no front.
		if (slope > pixel * 4 || Math.abs(here) > slope * 1.6) return colour;
		return kind == Large.WARM ? 0xFFFF4848 : kind == Large.COLD ? 0xFF48A0FF : 0xFFC060E0;
	}

	private static void spawn(int i) {
		double span = SPAN[mode - 1];
		x[i] = centreX + (random.nextDouble() - 0.5) * span;
		z[i] = centreZ + (random.nextDouble() - 0.5) * span;
		life[i] = 1.5F + 3 * random.nextFloat();
	}

	/** Keeps the streaks on their place on the ground as the player walks. */
	private static void shift(int dx, int dz) {
		Arrays.fill(spare, 0);
		for (int row = Math.max(0, -dz); row < Math.min(SIZE, SIZE - dz); row++) {
			int from = (row + dz) * SIZE + Math.max(0, dx), to = row * SIZE + Math.max(0, -dx), length = SIZE - Math.abs(dx);
			if (length <= 0) break;
			System.arraycopy(trail, from, spare, to, length);
			System.arraycopy(tint, from, spareTint, to, length);
		}
		float[] a = trail;
		trail = spare;
		spare = a;
		int[] c = tint;
		tint = spareTint;
		spareTint = c;
	}

	private static void step(Minecraft client, Grid grid, double seconds) {
		double pixel = SPAN[mode - 1] / SIZE, faster = FASTER[mode - 1];
		int dx = (int) ((client.player.getX() - centreX) / pixel), dz = (int) ((client.player.getZ() - centreZ) / pixel);
		if (dx != 0 || dz != 0) {
			shift(dx, dz);
			centreX += dx * pixel;
			centreZ += dz * pixel;
		}
		float fade = (float) Math.pow(mode == 1 ? 0.07 : 0.02, seconds);
		for (int i = 0; i < trail.length; i++) trail[i] *= fade;
		for (int i = 0; i < TRACERS; i++) {
			if ((life[i] -= (float) seconds) < 0) spawn(i);
			double u = value(grid, x[i], z[i], U), v = value(grid, x[i], z[i], V);
			double px = (x[i] - centreX) / pixel + SIZE / 2, pz = (z[i] - centreZ) / pixel + SIZE / 2;
			x[i] += u * faster * seconds;
			z[i] += v * faster * seconds;
			double qx = (x[i] - centreX) / pixel + SIZE / 2, qz = (z[i] - centreZ) / pixel + SIZE / 2;
			if (qx < 0 || qz < 0 || qx >= SIZE - 1 || qz >= SIZE - 1) {
				spawn(i);
				continue;
			}
			int colour = speedColour(Math.hypot(u, v));
			int dots = 1 + (int) Math.max(Math.abs(qx - px), Math.abs(qz - pz));
			for (int k = 1; k <= dots; k++) {
				int cx = (int) (px + (qx - px) * k / dots), cz = (int) (pz + (qz - pz) * k / dots);
				if (cx < 0 || cz < 0 || cx >= SIZE - 1 || cz >= SIZE - 1) continue;
				int at = cz * SIZE + cx;
				trail[at] = 1;
				tint[at] = colour;
			}
		}
	}

	private static void upload(Grid grid) {
		double pixel = SPAN[mode - 1] / SIZE;
		int dx = (int) Math.round((centreX - grid.centreX) / pixel), dz = (int) Math.round((centreZ - grid.centreZ) / pixel);
		if (texture == null) {
			GpuTexture pixels = RenderSystem.getDevice().createTexture("Candela weather motion",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, SIZE, SIZE, 1, 1);
			texture = new TextureResources(pixels, RenderSystem.getDevice().createTextureView(pixels),
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			Minecraft.getInstance().getTextureManager().registerProvider(ID, new ExternalTextureProvider(texture));
		}
		ByteBuffer bytes = MemoryUtil.memAlloc(SIZE * SIZE * 4);
		try {
			for (int i = 0; i < SIZE * SIZE; i++) {
				int under = grid.back[Math.clamp(i / SIZE + dz, 0, SIZE - 1) * SIZE + Math.clamp(i % SIZE + dx, 0, SIZE - 1)];
				int colour = trail[i] > 0.03F ? mix(under, tint[i], trail[i]) : under;
				// Red and blue change places for the texture's byte order.
				bytes.putInt(i * 4, 0xFF000000 | (colour & 255) << 16 | colour & 0xFF00 | colour >> 16 & 255);
			}
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture.texture(), bytes, 0, 0, 0, 0, SIZE, SIZE);
		} finally {
			MemoryUtil.memFree(bytes);
		}
	}

	/** Draws the map at the right and returns the width left of it. */
	static int draw(GuiGraphicsExtractor graphics) {
		Minecraft client = Minecraft.getInstance();
		if (failed) {
			failed = false;
			clear();
			return graphics.guiWidth();
		}
		int width = graphics.guiWidth(), height = graphics.guiHeight();
		int side = Math.max(96, height / 2);
		int left = width - side - 6, top = Math.max(16, (height - side) / 2 - 16);
		Font font = client.font;
		if (client.level != seen) {
			seen = client.level;
			forget();
		}
		if (client.level.dimension() == Level.OVERWORLD) ask(client);
		long now = System.nanoTime();
		Grid grid = shown;
		if (grid != null && grid.span == SPAN[mode - 1] && now - stepped >= STEP) {
			double seconds = Math.min(0.1, (now - stepped) / 1e9);
			if (!begun) {
				begun = true;
				centreX = client.player.getX();
				centreZ = client.player.getZ();
				Arrays.fill(trail, 0);
				for (int i = 0; i < TRACERS; i++) spawn(i);
			}
			stepped = now;
			step(client, grid, seconds);
			upload(grid);
		}
		String title = mode == 1 ? "Air near the ground" : "Air at cloud height";
		graphics.fill(left - 3, top - 13, left + side + 3, top + side + 45, 0xC0101418);
		graphics.text(font, title, left, top - 11, 0xFFFFE070, true);
		if (grid == null || texture == null) {
			graphics.centeredText(font, client.level.dimension() != Level.OVERWORLD ? "no weather here" : known || busy ? "reading the air..." : "not known here", left + side / 2, top + side / 2, 0xFFFFFFFF);
			return left - 6;
		}
		graphics.blit(GuiPipeline.TEXTURED, ID, left, top, 0, 0, side, side, SIZE, SIZE, SIZE, SIZE);
		graphics.text(font, "N", left + side / 2 - 2, top + 2, 0xFFFFFFFF, true);
		graphics.fill(left + side / 2 - 2, top + side / 2 - 2, left + side / 2 + 2, top + side / 2 + 2, 0xFF000000);
		graphics.fill(left + side / 2 - 1, top + side / 2 - 1, left + side / 2 + 1, top + side / 2 + 1, 0xFFFF4040);
		int blocks = mode == 1 ? 200 : 2000;
		int bar = (int) Math.round(side * blocks / SPAN[mode - 1]);
		graphics.fill(left + 4, top + side - 5, left + 4 + bar, top + side - 3, 0xFFFFFFFF);
		graphics.text(font, mode == 1 ? "200 blocks" : "2 km", left + 4, top + side - 15, 0xFFFFFFFF, true);
		// The legend, in small letters.
		float small = Math.min(0.75F, side / 250F);
		graphics.pose().pushMatrix();
		graphics.pose().translate(left, top + side + 3);
		graphics.pose().scale(small, small);
		for (int i = 0; i < 60; i++) graphics.fill(i * 2, 0, i * 2 + 2, 7, speedColour(i * 12 / 60.0));
		graphics.text(font, "0 to 12+ blocks/s", 126, 0, 0xFFFFFFFF, true);
		graphics.text(font, "Streaks: air, " + (int) FASTER[mode - 1] + "x faster than real", 0, 11, 0xFFFFFFFF, true);
		graphics.text(font, mode == 1 ? "Back: blue cold, red warm" : "Back: purple low, brown high pressure", 0, 21, 0xFFFFFFFF, true);
		graphics.text(font, "White cloud, blue rain, purple storm", 0, 31, 0xFFFFFFFF, true);
		if (mode == 2) graphics.text(font, "Fronts: red warm, blue cold, violet mixed", 0, 41, 0xFFFFFFFF, true);
		graphics.pose().popMatrix();
		return left - 6;
	}
}
