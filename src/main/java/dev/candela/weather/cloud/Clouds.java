package dev.candela.weather.cloud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherMap;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * Stands in for the game's clouds while there is local weather: meshes the decks on a worker, one at a time, and draws
 * them into the game's own cloud pass. Render thread only. Whenever it declines, the game's clouds are drawn as usual.
 */
public final class Clouds {
	private static final boolean OTHER_MOD = FabricLoader.getInstance().isModLoaded("simpleclouds")
		|| FabricLoader.getInstance().isModLoaded("betterclouds");
	/** Share of the difference between the middle and low winds that tall clouds lean by. */
	private static final double LEAN = 0.6;
	/** Highest first: the order they are drawn in from below. */
	private static final CloudDeckState[] DECKS = {new CloudDeckState(CloudLayer.HIGH), new CloudDeckState(CloudLayer.MID),
		new CloudDeckState(CloudLayer.LOW)};
	private static final CloudDeckState LOW = DECKS[2];
	private static final CloudScheduler SCHEDULER = new CloudScheduler(DECKS);
	private static boolean active;
	/** For tests of the built in decks: they are drawn at every level, in place of the simulated sky. */
	public static boolean decksOnly;
	/** For tests: everything goes on, but the colour of the clouds is not drawn. */
	public static boolean hidden;
	/** The camera's height above the game's cloud height, which sets the drawing order. */
	private static double above;
	/** World height of the low deck shown. */
	private static double lowBase;

	static {
		// The game stops asking for clouds with no level or the setting off, so buffers are freed from here.
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (!wanted() || LocalWeather.wind() == null) release();
		});
	}

	private Clouds() {
	}

	/** Takes the game's inputs for this frame. True when these clouds are drawn instead of the game's. */
	public static boolean prepare(int color, CloudStatus status, float height, int range, Vec3 camera, long gameTime, float partial) {
		if (own(color, status, height, range, camera, gameTime, partial)) return true;
		// The game's clouds never stand in for the simulated sky: no clouds until ready.
		if (!wanted()) return false;
		for (CloudDeckState deck : DECKS) deck.visible = false;
		return active = true;
	}

	private static boolean own(int color, CloudStatus status, float height, int range, Vec3 camera, long gameTime, float partial) {
		active = false;
		SkyWind wind = LocalWeather.wind();
		WeatherMap from = LocalWeather.from(), to = LocalWeather.to();
		if (!wanted() || wind == null || from == null || to == null) {
			release();
			return false;
		}
		if (LOW.shown != null && LOW.shown.from().wind() != wind) release();
		held = true;
		if (spans(color, status, height, camera, wind, gameTime, partial)) return true;
		SCHEDULER.collect(wind);
		for (CloudDeckState deck : DECKS) {
			if (!deck.pass.busy()) continue;
			if (deck.pass.step()) {
				deck.shown = deck.arriving;
				deck.arriving = null;
			}
			// One upload a frame.
			break;
		}
		CloudQuality quality = CloudQuality.of(Feature.CLOUDS.get());
		double time = gameTime + (double) partial;
		boolean flat = status == CloudStatus.FAST;
		SCHEDULER.request(quality, wind, from, to, time, gameTime, camera, range, flat);
		above = camera.y - height;
		for (CloudDeckState deck : DECKS) deck.visible = false;
		if (LOW.shown == null) return false;
		for (CloudDeckState deck : DECKS) {
			if (deck.shown == null || !quality.has(deck.layer)) continue;
			show(deck, color, height, camera, wind, time, partial);
		}
		CloudShade.update(DECKS, wind, time, height);
		active = true;
		return true;
	}

	/** Whether anything is held that {@link #release} has to free. */
	private static boolean held;

	/** The simulated sky in place of the decks, once there is one. */
	private static boolean spans(int color, CloudStatus status, float height, Vec3 camera, SkyWind wind, long gameTime, float partial) {
		CloudQuality quality = CloudQuality.of(Feature.CLOUDS.get());
		// Forced kinds are a matter of the decks.
		if (decksOnly || SCHEDULER.only != null) {
			SpanClouds.release();
			return false;
		}
		if (!SpanClouds.prepare(color, quality, status == CloudStatus.FAST, height, camera, gameTime + (double) partial, partial)) {
			return false;
		}
		SCHEDULER.cancel();
		for (CloudDeckState deck : DECKS) deck.release();
		SpanSky.updateShade(wind);
		CloudShade.poll();
		above = camera.y - height;
		active = true;
		return true;
	}

	private static void show(CloudDeckState deck, int color, float height, Vec3 camera, SkyWind wind, double time, float partial) {
		CloudBuild from = deck.shown.from();
		CloudPattern.Grid grid = deck.shown.grids()[0];
		double altitude = height + (double) deck.layer.rise() - camera.y;
		if (deck == LOW) lowBase = height + (double) deck.layer.rise();
		double x = (double) grid.originX() * grid.cell() + wind.offsetX(deck.layer.wind(), time) - camera.x;
		double z = (double) grid.originZ() * grid.cell() + wind.offsetZ(deck.layer.wind(), time) - camera.z;
		double leanX = 0, leanZ = 0;
		if (deck == LOW) {
			leanX = LEAN * (wind.velocityX(WindLayer.MID, time) - wind.velocityX(WindLayer.LOW, time));
			leanZ = LEAN * (wind.velocityZ(WindLayer.MID, time) - wind.velocityZ(WindLayer.LOW, time));
		}
		double most = Math.max(1, Math.hypot(leanX, leanZ) / 0.35);
		double reach = (from.radius() - 2) * (double) CloudBuild.cell(deck.layer, from.quality());
		deck.pass.frame(color, (float) x, (float) altitude, (float) z, from.quality().range(), (float) (leanX / most),
			(float) (leanZ / most), deck.layer.rise(), deck == LOW ? 0 : (float) reach, Math.floorMod(grid.originX() * grid.cell(), 4096),
			Math.floorMod(grid.originZ() * grid.cell(), 4096), CloudLight.now(from.quality(), partial));
		// Inside a cloud its far walls are what there is to see; sheets show from either side.
		int at = grid.index((int) Math.floor(-x / grid.cell()), (int) Math.floor(-z / grid.cell()));
		boolean inside = grid.filled(at) && -altitude >= grid.base()[at] - 0.5 && -altitude <= grid.top()[at] + 0.5;
		deck.bothSides = from.flat() || inside || deck != LOW && altitude < 0;
		deck.visible = true;
	}

	/** For rain: the low deck's base in world height, NaN while the game's clouds are drawn. */
	public static double lowBase() {
		if (SpanClouds.active()) return SpanSky.lowBase();
		return active && LOW.visible ? lowBase : Double.NaN;
	}

	/** For rain: whether the low deck shown has cloud over this place. */
	public static boolean lowFilled(double x, double z, double time) {
		if (SpanClouds.active()) return SpanSky.rainCloud(x, z);
		if (LOW.shown == null) return false;
		SkyWind wind = LOW.shown.from().wind();
		x -= wind.offsetX(LOW.layer.wind(), time);
		z -= wind.offsetZ(LOW.layer.wind(), time);
		for (CloudPattern.Grid grid : LOW.shown.grids()) {
			int dx = (int) Math.floor(x / grid.cell()) - grid.originX(), dz = (int) Math.floor(z / grid.cell()) - grid.originZ();
			if (grid.filled(grid.index(dx, dz))) return true;
		}
		return false;
	}

	/** True when the game's own draw should be skipped. */
	public static boolean render(CloudStatus status, RenderPass renderPass) {
		if (!active) return false;
		if (status != CloudStatus.OFF && !hidden) {
			CloudPass.TIME.begin(renderPass);
			RenderSystem.bindDefaultUniforms(renderPass);
			Matrix4f modelView = RenderSystem.getModelViewMatrixCopy();
			if (SpanClouds.active()) SpanClouds.draw(renderPass);
			// Farthest first, so nearer cloud blends over it.
			boolean below = above < CloudLayer.MID.rise();
			for (int i = 0; i < DECKS.length; i++) {
				CloudDeckState deck = DECKS[below ? i : DECKS.length - 1 - i];
				if (deck.visible) deck.pass.draw(renderPass, deck.bothSides, modelView);
			}
			CloudPass.TIME.end(renderPass);
			CloudDepth.drawn();
		}
		return true;
	}

	/** Repeats this frame's draws with depth only. The pass has no colour target. */
	static void drawDepth(RenderPass renderPass, GpuBufferSlice projection, Matrix4f modelView) {
		if (SpanClouds.active()) SpanClouds.drawDepth(renderPass, projection, modelView);
		for (CloudDeckState deck : DECKS) {
			if (deck.visible) deck.pass.drawDepth(renderPass, deck.bothSides, projection, modelView);
		}
	}

	/** For tests: show these kinds alone, whatever the weather; none returns to the weather. */
	public static void force(CloudKind... kinds) {
		SCHEDULER.only = kinds.length == 0 ? null : kinds.clone();
	}

	/**
	 * The share of the sky that holds low cloud, 0 with none shown. Counted within the shortest level's range, so every level
	 * answers for the same piece of sky.
	 */
	public static double filledShare() {
		CloudBuild.Built shown = LOW.shown;
		if (shown == null) return 0;
		double reach = (shown.from().radius() - 1) * (double) CloudPattern.BASE_CELL * CloudQuality.LOW.range()
			/ shown.from().quality().range();
		return CloudStats.share(shown.grids(), reach);
	}

	/** Mean column height in blocks of the low deck shown. */
	public static double meanHeight() {
		return LOW.shown == null ? 0 : CloudStats.mean(LOW.shown.grids(), true);
	}

	/** Mean column base in blocks above the low deck of what is shown. */
	public static double meanBase() {
		return LOW.shown == null ? 0 : CloudStats.mean(LOW.shown.grids(), false);
	}

	/** Cells filled in the deck shown, 0 with none. */
	public static int cells(CloudLayer layer) {
		int cells = 0;
		for (CloudDeckState deck : DECKS) {
			if (deck.layer != layer || !deck.visible) continue;
			for (CloudPattern.Grid grid : deck.shown.grids()) {
				for (long mask : grid.mask()) cells += mask != 0 ? 1 : 0;
			}
		}
		return cells;
	}

	/** How long the slowest of the shown meshes took on the worker. */
	public static double meshMilliseconds() {
		double most = 0;
		for (CloudDeckState deck : DECKS) {
			if (deck.shown != null) most = Math.max(most, deck.shown.milliseconds());
		}
		return most;
	}

	/** Vertex buffer memory held. */
	public static long bytes() {
		long sum = SpanClouds.bytes();
		for (CloudDeckState deck : DECKS) sum += deck.pass.bytes();
		return sum;
	}

	/** Quads being drawn, 0 while the game's clouds are in charge. */
	public static int quads() {
		int sum = SpanClouds.quads();
		for (CloudDeckState deck : DECKS) sum += active && deck.visible ? deck.pass.quads() : 0;
		return sum;
	}

	public static boolean active() {
		return active;
	}

	public static boolean allocated() {
		for (CloudDeckState deck : DECKS) {
			if (deck.pass.allocated()) return true;
		}
		return false;
	}

	public static double gpuMilliseconds() {
		return CloudPass.TIME.milliseconds();
	}

	private static boolean wanted() {
		return Settings.simulated() && !OTHER_MOD;
	}

	private static void release() {
		active = false;
		if (!held) return;
		held = false;
		SCHEDULER.cancel();
		CloudShade.release();
		SpanClouds.release();
		for (CloudDeckState deck : DECKS) deck.release();
		CloudDepth.release();
	}
}
