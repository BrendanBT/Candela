package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.Feature;
import dev.candela.Quality;
import dev.candela.Settings;
import dev.candela.distant.FarTerrain;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WeatherMap;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.span.AirSample;
import dev.candela.weather.span.WeatherSource;
import dev.candela.world.SurfaceSky;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/**
 * The sky worked out from sun and weather, at Extreme only: small tables redrawn over a few frames and faded in.
 * {@link #active()} is the one place that decides whether anything reads it.
 */
public final class PhysicalSky {
	/** Test hooks, NaN reads the world: haze, dust, ground albedo, thunder, cloud all round, cloud towards +x, rain. */
	public static final float[] FORCED = {Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN};
	/** Test hook: the weather inputs follow at once. */
	public static boolean instant;
	/** Test hook: the next redraw of the tables fails. */
	public static boolean forceFail;
	/** Test hook: false shows the physics without the game's colours. */
	public static boolean graded = true;
	public static final GpuTimer TIME = new GpuTimer();
	/** Longest time spent on the client thread since a test last cleared it. */
	public static long worstNanos;

	private static final GpuFormat FORMAT = GpuFormat.RGBA16_FLOAT;
	private static final RenderPassLayout LAYOUT = RenderPassLayout.simple("Candela sky table", FORMAT);
	private static final int WIDTH = 192, HEIGHT = 108;
	private static final RenderPipeline T_REF = table("t_ref", "SKY_TRANSMITTANCE", "SKY_REF");
	private static final RenderPipeline T = table("t", "SKY_TRANSMITTANCE");
	private static final RenderPipeline MS_REF = table("ms_ref", "SKY_MULTI", "SKY_REF", "SkyTSampler");
	private static final RenderPipeline MS = table("ms", "SKY_MULTI", "SkyTSampler");
	private static final RenderPipeline GRADE = table("grade", "SKY_GRADE", "SKY_REF", "SkyTSampler", "SkyMSRefSampler");
	private static final RenderPipeline VIEW = table("view", "SKY_VIEW", "SkyTSampler", "SkyMSSampler", "SkyRefSampler");
	private static final RenderPipeline SHOWN = table("shown", "SKY_SHOWN", "SkySourceSampler", "SkyBeforeSampler");
	private static final RenderPipeline AMBIENT = table("ambient", "SKY_AMBIENT", "SkySourceSampler");
	private static final RenderPipeline DRAW = RenderPipeline.builder()
		.withLocation(Candela.id("pipeline/sky/draw"))
		.withVertexShader("core/screentriangle")
		.withFragmentShader(Candela.id("core/sky_draw"))
		.withBindGroupLayout(BindGroupLayout.builder()
			.withUniform("SkyDraw", UniformType.UNIFORM_BUFFER)
			.withUniform("SkySampler", UniformType.COMBINED_IMAGE_SAMPLER)
			.build())
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();
	private static final int DATA_SIZE = dataSize();

	private static GpuTextureView tRef, msRef, t, ms, grade, shown, ambient;
	private static final GpuTextureView[] views = new GpuTextureView[2];
	private static MappableRingBuffer data, draw;
	private static ClientLevel level;
	private static final SkySchedule schedule = new SkySchedule();
	private static long lastFrame;
	private static int frames;
	private static boolean shownStale = true;
	/** Set by any failure: the game's sky is used from then on. */
	private static boolean failed;

	// What the running redraw was started with.
	private static final float[] frozen = new float[4 * 39];
	private static float drawnHaze = -1, drawnDust, drawnAlbedo, drawnAngle, drawnAltitude;
	private static boolean airStale;

	// What the world says, smoothed.
	private static float haze = 1, dust, albedo = 0.3F, thunder;
	private static float hazeWant = 1, dustWant, albedoWant = 0.3F;
	private static final float[] cover = new float[128];
	private static final float[] coverWant = new float[128];
	private static int coverNext;
	private static final AirSample air = new AirSample();
	private static final float[] anchors = new float[9];
	private static final float[] sunNow = new float[3];
	private static final float[] sunHigh = new float[3];
	private static final Vector4f fogScratch = new Vector4f();
	private static final Matrix4f clipToWorld = new Matrix4f();

	private PhysicalSky() {
	}

	/** For tests: a channel of the game's colour overhead (0 to 2), side on (3 to 5) or towards the sun (6 to 8), linear. */
	public static float anchor(int i) {
		return anchors[i];
	}

	/** Whether this frame's sky is the physical one. */
	public static boolean active() {
		ClientLevel world = Minecraft.getInstance().level;
		return !failed && Settings.enabled && Settings.physicalSky && Settings.localWeather && !dev.candela.Health.broken() && world != null
			&& world.dimensionType().skybox() == DimensionType.Skybox.OVERWORLD
			&& Feature.WEATHER.get() == Quality.ULTRA && Feature.CLOUDS.get() == Quality.ULTRA;
	}

	/** Whether the tables hold a sky that can be read. */
	public static boolean ready() {
		return schedule.ready && active();
	}

	public static GpuTextureView view() {
		return shown;
	}

	public static GpuTextureView ambient() {
		return ambient;
	}

	public static GpuSampler sampler() {
		return RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR);
	}

	private static RenderPipeline table(String name, String... uses) {
		BindGroupLayout.Builder layout = BindGroupLayout.builder().withUniform("SkyData", UniformType.UNIFORM_BUFFER);
		RenderPipeline.Builder builder = RenderPipeline.builder()
			.withLocation(Candela.id("pipeline/sky/" + name))
			.withVertexShader("core/screentriangle")
			.withFragmentShader(Candela.id("core/sky_tables"))
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withColorTargetState(ColorTargetState.DEFAULT);
		for (String use : uses) {
			if (use.endsWith("Sampler")) layout.withUniform(use, UniformType.COMBINED_IMAGE_SAMPLER);
			else builder.withShaderDefine(use);
		}
		return builder.withBindGroupLayout(layout.build()).build();
	}

	private static int dataSize() {
		Std140SizeCalculator size = new Std140SizeCalculator();
		for (int i = 0; i < 39; i++) size.putVec4();
		return size.get();
	}

	/**
	 * Once a frame, before anything is drawn: reads the world, moves the redraw on and fades.
	 *
	 * @param eye         the camera
	 * @param worldToClip camera-relative position to clip space
	 */
	static void update(LevelRenderState state, Vec3 eye, Matrix4f worldToClip) {
		try {
			redraw(state, eye, worldToClip);
		} catch (RuntimeException e) {
			fail(e);
		}
	}

	private static void fail(RuntimeException e) {
		failed = true;
		schedule.reset();
		Candela.LOGGER.error("The physical sky failed; the game's sky is used", e);
	}

	private static void redraw(LevelRenderState state, Vec3 eye, Matrix4f worldToClip) {
		ClientLevel world = Minecraft.getInstance().level;
		if (!active()) {
			schedule.reset();
			return;
		}
		if (forceFail) throw new IllegalStateException("Forced by a test");
		long start = System.nanoTime();
		if (tRef == null) create();
		if (world != level) {
			level = world;
			schedule.reset();
		}
		float seconds = Math.min((start - lastFrame) / 1.0e9F, 1.0F);
		lastFrame = start;
		read(state, world, eye, seconds, !schedule.ready);
		data.rotate();
		draw.rotate();
		try (GpuBufferSlice.MappedView view = draw.currentBuffer().map(false, true)) {
			Std140Builder.intoBuffer(view.data()).putMat4f(clipToWorld.set(worldToClip).invert());
		}

		float angle = state.skyRenderState.sunAngle;
		float altitude = SkyAir.altitude(eye.y);
		float turned = Math.abs((float) Math.IEEEremainder(angle - drawnAngle, Math.PI * 2));
		// The time was set, not passed: all at once.
		boolean jumped = schedule.ready && turned > 0.05F;
		if (schedule.fade(seconds)) shownStale = true;
		if (jumped || !schedule.ready || schedule.free() && changed(turned, angle, altitude)) {
			freeze(angle, altitude);
			schedule.start(jumped);
		}
		boolean all = schedule.atOnce();
		TIME.begin();
		if (!schedule.ready) {
			pass(T_REF, tRef, 0, 0);
			pass(MS_REF, msRef, 0, 0, "SkyTSampler", tRef);
		}
		while (schedule.step >= 0) {
			draw(schedule.step);
			if (schedule.drawn()) shownStale = true;
			if (!all) break;
		}
		// The GPU reads the buffer only when the frame is sent, so once is enough.
		write(data, schedule.fade, dip(eye.y));
		if (shownStale) {
			pass(SHOWN, shown, 0, 0, "SkySourceSampler", views[schedule.front], "SkyBeforeSampler", views[1 - schedule.front]);
			pass(AMBIENT, ambient, 0, 0, "SkySourceSampler", shown);
			shownStale = schedule.fade < 1;
		}
		TIME.end();
		worstNanos = Math.max(worstNanos, System.nanoTime() - start);
	}

	private static boolean changed(float turned, float angle, float altitude) {
		float limit = (float) Math.toRadians(Math.abs(Math.cos(angle)) < 0.2 ? 0.2 : 0.4);
		if (turned > limit || Math.abs(altitude - drawnAltitude) > 0.4F) return true;
		if (Math.abs(haze - drawnHaze) > 0.03F * drawnHaze || Math.abs(dust - drawnDust) > 0.02F || Math.abs(albedo - drawnAlbedo) > 0.03F) return true;
		for (int i = 0; i < 9; i++) {
			if (Math.abs(anchors[i] - frozen[12 + (i / 3) * 4 + i % 3]) > 0.004F) return true;
		}
		if (Math.abs(thunder - frozen[9]) > 0.03F || Math.abs(rain - frozen[8]) > 0.03F || frozen[10] != (graded ? 1 : 0)) return true;
		for (int i = 0; i < 128; i++) {
			if (Math.abs(cover[i] - frozen[28 + i]) > 0.06F) return true;
		}
		return false;
	}

	private static float rain;

	private static void freeze(float angle, float altitude) {
		airStale = !schedule.ready || Math.abs(haze - drawnHaze) > 0.05F * drawnHaze || Math.abs(dust - drawnDust) > 0.02F
			|| Math.abs(albedo - drawnAlbedo) > 0.03F;
		drawnAngle = angle;
		drawnAltitude = altitude;
		if (airStale) {
			drawnHaze = haze;
			drawnDust = dust;
			drawnAlbedo = albedo;
		}
		put(0, (float) -Math.sin(angle), (float) Math.cos(angle), 0, altitude);
		put(1, drawnHaze, drawnDust, drawnAlbedo, 1);
		put(2, rain, thunder, graded ? 1 : 0, 0);
		for (int i = 0; i < 3; i++) put(3 + i, anchors[i * 3], anchors[i * 3 + 1], anchors[i * 3 + 2], 0);
		put(6, 0, 0, 0, 0);
		System.arraycopy(cover, 0, frozen, 28, 128);
	}

	private static void put(int at, float x, float y, float z, float w) {
		frozen[at * 4] = x;
		frozen[at * 4 + 1] = y;
		frozen[at * 4 + 2] = z;
		frozen[at * 4 + 3] = w;
	}

	/** The redraw's values, with this frame's fade and bend. */
	private static void write(MappableRingBuffer buffer, float share, float bend) {
		frozen[11] = share;
		frozen[24] = bend;
		try (GpuBufferSlice.MappedView view = buffer.currentBuffer().map(false, true)) {
			Std140Builder out = Std140Builder.intoBuffer(view.data());
			for (int i = 0; i < 39; i++) out.putVec4(frozen[i * 4], frozen[i * 4 + 1], frozen[i * 4 + 2], frozen[i * 4 + 3]);
		}
	}

	private static void draw(int part) {
		if (part == 0) {
			if (airStale) pass(T, t, 0, 0);
		} else if (part == 1) {
			if (airStale) pass(MS, ms, 0, 0, "SkyTSampler", t);
		} else if (part == 2) {
			pass(GRADE, grade, 0, 0, "SkyTSampler", tRef, "SkyMSRefSampler", msRef);
		} else {
			pass(VIEW, views[1 - schedule.front], (part - 3) * (WIDTH / SkySchedule.STRIPS), WIDTH / SkySchedule.STRIPS, "SkyTSampler", t, "SkyMSSampler", ms, "SkyRefSampler", grade);
		}
	}

	/** One full-screen triangle into a table, or into a strip of it. */
	private static void pass(RenderPipeline pipeline, GpuTextureView target, int left, int width, Object... textures) {
		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Candela sky table", LAYOUT, target)) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
			if (width > 0) pass.enableScissor(left, 0, width, HEIGHT);
			pass.setUniform("SkyData", data.currentBuffer());
			for (int i = 0; i < textures.length; i += 2) {
				pass.setUniform((String) textures[i], (GpuTextureView) textures[i + 1], sampler());
			}
			pass.draw(3, 1, 0, 0);
		}
	}

	private static void create() {
		tRef = texture("transmittance reference", 128, 32);
		t = texture("transmittance", 128, 32);
		msRef = texture("scatter reference", 16, 16);
		ms = texture("scatter", 16, 16);
		grade = texture("grade", 3, 2);
		for (int i = 0; i < 2; i++) views[i] = texture("view " + i, WIDTH, HEIGHT);
		shown = texture("shown", WIDTH, HEIGHT);
		ambient = texture("ambient", 6, 1);
		data = new MappableRingBuffer(() -> "Candela sky data", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, DATA_SIZE);
		draw = new MappableRingBuffer(() -> "Candela sky draw", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE,
			new Std140SizeCalculator().putMat4f().get());
	}

	private static GpuTextureView texture(String name, int width, int height) {
		GpuTexture texture = RenderSystem.getDevice().createTexture("Candela sky " + name,
			GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC, FORMAT, width, height, 1, 1);
		return RenderSystem.getDevice().createTextureView(texture);
	}

	/** Draws the sky into the game's sky pass in place of its disc. */
	public static boolean draw(RenderPass pass) {
		if (!ready()) return false;
		try {
			pass.setPipeline(RenderSystem.getCompiledPipeline(DRAW, pass.activeSubpass()));
			pass.setUniform("SkyDraw", draw.currentBuffer());
			pass.setUniform("SkySampler", shown, sampler());
			pass.draw(3, 1, 0, 0);
		} catch (RuntimeException e) {
			fail(e);
			return false;
		}
		return true;
	}

	/** What haze leaves of the sun, moon and stars: they fade as the light towards the higher of sun and moon does. */
	public static float celestial(float strength, float sunAngle) {
		if (!ready()) return strength;
		SkyAir.transmittance(drawnAltitude, Math.abs(Math.cos(sunAngle)), drawnHaze, drawnDust, sunNow);
		SkyAir.transmittance(drawnAltitude, Math.abs(Math.cos(sunAngle)), 1, 0, sunHigh);
		return strength * Math.clamp((sunNow[1] + 0.02F) / (sunHigh[1] + 0.02F), 0.25F, 1.0F);
	}

	/**
	 * The sun's colour at a height: the game's noon sun through the air, against the sun at 60 degrees, with the
	 * brightness the given colour had.
	 */
	static void sunColour(Vector3f light, float mu, double y) {
		SkyAir.transmittance(SkyAir.altitude(y), mu, haze, dust, sunNow);
		SkyAir.transmittance(SkyAir.altitude(y), 0.866, 1, 0, sunHigh);
		float red = sunNow[0] / sunHigh[0], green = 0.95F * sunNow[1] / sunHigh[1], blue = 0.85F * sunNow[2] / sunHigh[2];
		float peak = Math.max(red, Math.max(green, blue));
		if (peak <= 1.0e-4F) return;
		float level = Math.max(light.x, Math.max(light.y, light.z)) / peak;
		light.set(red * level, green * level, blue * level);
	}

	/** How far below level the drawn horizon lies. */
	private static float dip(double eyeY) {
		float[] curve = FarTerrain.horizon();
		if (curve[1] <= 0) return 0;
		double highest = -Math.PI / 2;
		for (int i = 1; i <= 24; i++) {
			double distance = curve[2] * i / 24.0;
			double past = Math.max(distance - curve[0], 0);
			highest = Math.max(highest, Math.atan((63 - eyeY - past * past * curve[1]) / distance));
		}
		return (float) Math.clamp(-highest, 0, 0.15);
	}

	private static void read(LevelRenderState state, ClientLevel world, Vec3 eye, float seconds, boolean first) {
		// The game's colours, which already hold biome, time, rain and thunder.
		Vector3fc sky = state.skyRenderState.skyColor;
		Vector4f fog = state.cameraRenderState.fogData.color;
		Vector3fc low = world.environmentAttributes().getValue(EnvironmentAttributes.FOG_COLOR, eye);
		if (low != null) fogScratch.set(low.x(), low.y(), low.z(), 1);
		else fogScratch.set(fog);
		Vector3f haze = SurfaceSky.skyHaze(fogScratch);
		Vector4fc sunset = state.skyRenderState.sunriseAndSunsetColor;
		float amount = sunset == null ? 0 : sunset.w() * Math.clamp(state.skyRenderState.rainBrightness, 0, 1);
		for (int c = 0; c < 3; c++) {
			float top = sky == null ? haze.get(c) : sky.get(c);
			float zenith = top;
			float side = haze.get(c) + (top - haze.get(c)) * 0.146F;
			float toward = sunset == null ? side : side + ((c == 0 ? sunset.x() : c == 1 ? sunset.y() : sunset.z()) - side) * amount;
			anchors[c] = (float) Math.pow(zenith, 2.2);
			anchors[3 + c] = (float) Math.pow(side, 2.2);
			anchors[6 + c] = (float) Math.pow(toward, 2.2);
		}
		long time = world.getGameTime();
		rain = forced(6, world.getRainLevel(1));
		WeatherSource source = AtmosphereFeed.source();
		BlockPos at = BlockPos.containing(eye);
		if (first || frames % 20 == 0) {
			if (source != null && source.air(eye.x, eye.y, eye.z, time, air)) {
				float amountOfHaze = Math.clamp((air.extinction - 0.00025F) / 0.000245F, 0.5F, 12.0F);
				// Rain everywhere is in the game's colours already, so it does not count a second time.
				hazeWant = amountOfHaze + (1 - amountOfHaze) * rain;
				dustWant = air.dust;
			} else {
				hazeWant = 1;
				dustWant = 0;
			}
			var biome = world.getBiome(at);
			albedoWant = biome.value().coldEnoughToSnow(at, world.getSeaLevel()) ? 0.7F : biome.is(BiomeTags.IS_OCEAN) ? 0.07F : 0.3F;
		}
		// 32 azimuths by 4 distances, a few each frame.
		for (int n = 0; n < (first ? 128 : 2); n++) {
			int i = coverNext;
			coverNext = (coverNext + 1) % 128;
			double angle = (i / 4) * Math.PI / 16;
			double distance = (i % 4 == 0 ? 250 : i % 4 == 1 ? 1000 : i % 4 == 2 ? 2500 : 5000) / SkyAir.SCALE;
			double x = eye.x + Math.cos(angle) * distance, z = eye.z + Math.sin(angle) * distance;
			coverWant[i] = Math.clamp(Math.max(LocalWeather.sample(WeatherMap.LOW, x, z, time), LocalWeather.sample(WeatherMap.MID, x, z, time)), 0, 1);
		}
		frames++;
		float step = first || instant ? 1 : 1 - (float) Math.exp(-seconds / 10);
		float quick = first || instant ? 1 : 1 - (float) Math.exp(-seconds / 3);
		PhysicalSky.haze += (forced(0, hazeWant) - PhysicalSky.haze) * step;
		dust += (forced(1, dustWant) - dust) * step;
		albedo += (forced(2, albedoWant) - albedo) * step;
		float overhead = 0;
		for (int i = 0; i < 128; i++) {
			int azimuth = i / 4;
			float want = forced(azimuth <= 4 || azimuth >= 28 ? 5 : 4, forced(4, coverWant[i]));
			cover[i] += (want - cover[i]) * quick;
			if (i % 4 == 0) overhead += cover[i] / 32;
		}
		thunder += (forced(3, world.getThunderLevel(1) * overhead) - thunder) * step;
	}

	private static float forced(int i, float value) {
		return Float.isNaN(FORCED[i]) ? value : FORCED[i];
	}
}
