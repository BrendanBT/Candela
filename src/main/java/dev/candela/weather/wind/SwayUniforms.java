package dev.candela.weather.wind;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Settings;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.local.LocalWindGpu;
import dev.candela.weather.local.WindFrame;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** The {@code Sway} block, written once a frame before the terrain passes, and its binding in each of them. */
public final class SwayUniforms {
	/** Debug: shift each class by its own distance. Read every frame. */
	public static final String DEBUG_PROPERTY = "candela.swayDebug";
	/** For tests: game ticks to use instead of the level's. */
	public static final String TICKS_PROPERTY = "candela.swayTicks";
	/** For tests: 0..1, used instead of the level's rain and thunder. */
	public static final String STORM_PROPERTY = "candela.swayStorm";
	private static final int SIZE = new Std140SizeCalculator().putVec4().putVec4().putVec4().putVec4().putIVec4().putVec4()
		.putVec4().get();
	/** Ticks in which the water's push closes all but 1/e of its gap to the wind's. */
	private static final double WATER_TICKS = 100;

	private static @Nullable MappableRingBuffer ubo;
	private static @Nullable GpuTextureView empty;
	// The last frame's values, for motion vectors: time, wind direction, strength, gust and travel.
	private static float time, dirX = 1.0F, dirZ, strength, gust, driftX, driftZ;
	/** The push of the water on its plants, which turns slower than the air, and the raw ticks it was last moved at. */
	private static double waterX, waterZ, waterTicks = Double.NaN;

	private SwayUniforms() {
	}

	/** Has to run outside a render pass. */
	public static void prepare() {
		LocalWindGpu.prepare();
		if (ubo == null) {
			ubo = new MappableRingBuffer(() -> "Candela sway", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, SIZE);
			// Stands in until there is a table: every sprite is then still.
			GpuTexture texture = RenderSystem.getDevice().createTexture("Candela empty sway table",
				GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, 1, 1, 1, 1);
			ByteBuffer zero = MemoryUtil.memCalloc(4);
			try {
				RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, zero, 0, 0, 0, 0, 1, 1);
			} finally {
				MemoryUtil.memFree(zero);
			}
			empty = RenderSystem.getDevice().createTextureView(texture);
		}
		Minecraft client = Minecraft.getInstance();
		float previousTime = time, previousX = dirX, previousZ = dirZ, previousStrength = strength, previousGust = gust;
		float previousDriftX = driftX, previousDriftZ = driftZ;
		update(client);
		Vec3 camera = client.gameRenderer.mainCamera().position();
		int x = (int) Math.floor(camera.x);
		int y = (int) Math.floor(camera.y);
		int z = (int) Math.floor(camera.z);
		ubo.rotate();
		try (var map = ubo.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(map.data())
				.putVec4(time, previousTime, Settings.windSway && strength > 0.0F ? 1.0F : 0.0F, Boolean.getBoolean(DEBUG_PROPERTY) ? 1.0F : 0.0F)
				.putVec4(dirX, dirZ, strength, gust)
				.putVec4(previousX, previousZ, previousStrength, previousGust)
				.putVec4(driftX, driftZ, previousDriftX, previousDriftZ)
				.putIVec4(x, y, z, 0)
				.putVec4((float) (camera.x - x), (float) (camera.y - y), (float) (camera.z - z), 0.0F)
				.putVec4((float) waterX, (float) waterZ, 0.0F, 0.0F);
		}
	}

	/** The wind now, from {@link WindFrame}: setting the time of day does not move it. */
	private static void update(Minecraft client) {
		SkyWind wind = LocalWeather.wind();
		double[] felt = WindFrame.felt();
		if (felt == null) {
			strength = 0.0F;
			return;
		}
		double raw = client.level.getGameTime() + (double) client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		String fixed = System.getProperty(TICKS_PROPERTY);
		double ticks = fixed != null ? Double.parseDouble(fixed) : raw;
		String storm = System.getProperty(STORM_PROPERTY);
		// Wraps every hour; the shader's frequencies are whole cycles per hour.
		time = (float) (ticks % 72000.0 / 20.0);
		double speed = Math.hypot(felt[0], felt[1]);
		if (speed > 1.0e-4) {
			dirX = (float) (felt[0] / speed);
			dirZ = (float) (felt[1] / speed);
		}
		strength = (float) Math.max(0.001, response(speed));
		gust = (float) felt[2];
		if (storm != null) {
			double order = Double.parseDouble(storm);
			strength *= (float) (1 + 0.6 * order);
			gust = (float) wind.gustiness(WindLayer.LOW, ticks, order);
		}
		driftX = (float) felt[3];
		driftZ = (float) felt[4];
		push(raw, fixed != null);
	}

	/** How far a plant bends in a wind, 1 at 4.5 blocks a second: stiffer the further it is bent. sway.glsl has the same. */
	private static double response(double speed) {
		double u = speed / 4.5;
		return 1.5 * u / (0.5 + u);
	}

	/** Lets the water follow the wind. When the server sets the clock back it stays as it is. */
	private static void push(double raw, boolean held) {
		double size = 0.8 + 0.2 * strength, targetX = dirX * size, targetZ = dirZ * size;
		double d = raw - waterTicks;
		if (held || Double.isNaN(waterTicks)) {
			waterX = targetX;
			waterZ = targetZ;
		} else if (d > 0) {
			double share = 1 - Math.exp(-d / WATER_TICKS);
			waterX += (targetX - waterX) * share;
			waterZ += (targetZ - waterZ) * share;
		}
		waterTicks = raw;
	}

	/** How far the last frame's wind bent plants; 1 is a normal breeze. */
	public static float strength() {
		return strength;
	}

	/** Where the last frame's wind blew towards, a unit vector. */
	public static float dirX() {
		return dirX;
	}

	public static float dirZ() {
		return dirZ;
	}

	public static float gust() {
		return gust;
	}

	/** The push on water plants, east and south; about 1 long in a normal breeze. */
	public static double waterX() {
		return waterX;
	}

	public static double waterZ() {
		return waterZ;
	}

	/** Pipelines that do not declare these names ignore them. */
	public static void bind(RenderPass pass) {
		if (ubo == null) return;
		GpuTextureView table = SwayAtlas.view();
		LocalWindGpu.bind(pass);
		pass.setUniform("Sway", ubo.currentBuffer());
		pass.setUniform("SwayAtlas", table != null ? table : empty, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
	}
}
