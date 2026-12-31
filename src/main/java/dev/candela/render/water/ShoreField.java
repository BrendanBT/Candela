package dev.candela.render.water;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.candela.Candela;
import dev.candela.render.WaveWind;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Water depth and distance to shore around the camera, for include/surf.glsl. Surveyed on the client thread, the
 * distances solved on a background worker, uploaded when ready. Three textures: level, depth, distance and openness; the
 * water's tint; and the join, how far the open sea stands in for the surf. Only the join is eased: the crests of the
 * surf hang on the distance, and would race if that moved.
 */
public final class ShoreField {
	private static final int SIDE = ShoreSurvey.SIDE;
	/** The first window has to appear soon; later ones only follow the player and changed blocks. */
	private static final int FIRST = 6144, LATER = 768;
	/** A source block's surface above its block height. */
	private static final float FILL = 0.888889F;
	/** Most the join moves in a second. */
	private static final double JOINING = 0.5;
	/** Columns this near the eye may be in sight: new ones there begin as surf. */
	private static final int SEEN = 64;

	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static @Nullable ShoreSurvey survey;
	private static volatile @Nullable Solved done;
	/** A window is with the worker, and whether it is of a level since left. Never two at once. */
	private static boolean busy, stale;
	private static @Nullable GpuTexture field, tint, joinTexture;
	private static @Nullable GpuTextureView fieldView, tintView, joinView;
	private static int originX, originZ;
	private static boolean uploaded;
	private static @Nullable Solved shown;
	/** What the textures hold: the join, and the distance, which waits for the join where a shore went away. */
	private static float[] join = new float[SIDE * SIDE], dist = new float[SIDE * SIDE];
	private static @Nullable ByteBuffer joinBytes;
	/** Some join is still on its way to its goal. */
	private static boolean moving;
	private static long last;

	/** For tests: nanoseconds of the last frame that moved the join, and how many did. */
	public static long spent;
	public static int writes;

	/** {@code goal}: what the join of each column moves to. */
	private record Solved(ShoreSurvey survey, float[] distance, float[] goal) {
		Solved(ShoreSurvey survey, float[] distance) {
			this(survey, distance, goals(distance));
		}
	}

	private ShoreField() {
	}

	/** Once a frame, outside any render pass. */
	static void frame(ClientLevel level, Vec3 eye) {
		if (field == null) create();
		long now = System.nanoTime();
		double step = Math.min((now - last) * 1.0e-9, 0.1);
		last = now;
		if (!world.refersTo(level)) {
			world = new WeakReference<>(level);
			survey = null;
			stale = busy;
			uploaded = false;
		}
		Solved solved = done;
		if (solved != null) {
			done = null;
			busy = false;
			if (!stale) upload(solved, eye);
			stale = false;
		}
		if (moving && uploaded) move(step);
		if (busy) return;
		if (survey == null) survey = new ShoreSurvey((int) Math.floor(eye.x), (int) Math.floor(eye.z), level.getSeaLevel());
		if (!survey.step(level, uploaded ? LATER : FIRST)) return;
		ShoreSurvey whole = survey;
		survey = null;
		busy = true;
		Util.backgroundExecutor().execute(() -> {
			try {
				done = new Solved(whole, ShoreDistance.solve(SIDE, whole.level, whole.open));
			} catch (RuntimeException e) {
				Candela.LOGGER.warn("Shore field failed", e);
				done = new Solved(whole, new float[SIDE * SIDE]);
			}
		});
	}

	/** Makes the textures without surveying: every pipeline that names them needs them bound. */
	static void idle() {
		if (field == null) create();
		uploaded = false;
		survey = null;
	}

	private static void create() {
		int usage = GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST;
		field = RenderSystem.getDevice().createTexture("Candela shore field", usage, GpuFormat.RGBA16_FLOAT, SIDE, SIDE, 1, 1);
		tint = RenderSystem.getDevice().createTexture("Candela shore tint", usage, GpuFormat.RGBA8_UNORM, SIDE, SIDE, 1, 1);
		joinTexture = RenderSystem.getDevice().createTexture("Candela shore join", usage, GpuFormat.R8_UNORM, SIDE, SIDE, 1, 1);
		fieldView = RenderSystem.getDevice().createTextureView(field);
		tintView = RenderSystem.getDevice().createTextureView(tint);
		joinView = RenderSystem.getDevice().createTextureView(joinTexture);
		joinBytes = MemoryUtil.memAlloc(SIDE * SIDE);
	}

	private static void upload(Solved solved, Vec3 eye) {
		ShoreSurvey from = solved.survey;
		carry(solved, eye);
		ByteBuffer colors = MemoryUtil.memAlloc(SIDE * SIDE * 4);
		try {
			for (int i = 0; i < SIDE * SIDE; i++) {
				int color = from.tint[i];
				colors.put(i * 4, (byte) (color >> 16)).put(i * 4 + 1, (byte) (color >> 8)).put(i * 4 + 2, (byte) color).put(i * 4 + 3, (byte) -1);
			}
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(tint, colors, 0, 0, 0, 0, SIDE, SIDE);
		} finally {
			MemoryUtil.memFree(colors);
		}
		writeField(from);
		writeJoin();
		originX = from.originX;
		originZ = from.originZ;
		uploaded = true;
		shown = solved;
	}

	/** Join and distance of the new window from those of the old one, while {@link #originX} is still the old one's. */
	private static void carry(Solved solved, Vec3 eye) {
		ShoreSurvey from = solved.survey;
		int east = from.originX - originX, south = from.originZ - originZ;
		float[] oldJoin = join, oldDist = dist;
		join = solved.goal.clone();
		dist = solved.distance.clone();
		moving = false;
		if (!uploaded || Boolean.getBoolean(WaveWind.SNAP_PROPERTY) || Math.abs(east) >= SIDE || Math.abs(south) >= SIDE) return;
		for (int i = 0; i < SIDE * SIDE; i++) {
			int column = i % SIDE, row = i / SIDE, x = column + east, z = row + south;
			if (x >= 0 && z >= 0 && x < SIDE && z < SIDE) {
				join[i] = (float) Math.min(oldJoin[x + z * SIDE], taper(i));
				// Half a block at least, as water at a shore: the mesh leaves out what was land.
				if (solved.goal[i] >= 1 && join[i] < 1) dist[i] = Math.max(oldDist[x + z * SIDE], 0.5F);
			} else if (Math.max(Math.abs(from.originX + column + 0.5 - eye.x), Math.abs(from.originZ + row + 0.5 - eye.z)) < SEEN) {
				join[i] = 0;
			}
			moving |= join[i] != solved.goal[i];
		}
	}

	/** Moves the join evenly towards its goal; the distances held back follow when all of it is there. */
	private static void move(double step) {
		long start = System.nanoTime();
		float most = (float) (JOINING * step);
		float[] goal = shown.goal;
		moving = false;
		for (int i = 0; i < join.length; i++) {
			float left = goal[i] - join[i];
			if (left == 0) continue;
			if (Math.abs(left) <= most) {
				join[i] = goal[i];
			} else {
				join[i] += Math.copySign(most, left);
				moving = true;
			}
		}
		writeJoin();
		if (!moving && !Arrays.equals(dist, shown.distance)) {
			dist = shown.distance.clone();
			writeField(shown.survey);
		}
		spent = System.nanoTime() - start;
		writes++;
	}

	/** The open sea alone from 18 blocks off the shore, none of it within 7 or at the window's edge. */
	private static float[] goals(float[] distance) {
		float[] goal = new float[SIDE * SIDE];
		for (int i = 0; i < goal.length; i++) {
			goal[i] = (float) (SeaSurface.smoothstep(7, 18, distance[i]) * taper(i));
		}
		return goal;
	}

	/** Most the join of a column may be: nothing at the window's side, where the field ends. */
	private static double taper(int i) {
		int column = i % SIDE, row = i / SIDE;
		return SeaSurface.smoothstep(1, 12, Math.min(Math.min(column, SIDE - 1 - column), Math.min(row, SIDE - 1 - row)));
	}

	private static void writeField(ShoreSurvey from) {
		ByteBuffer data = MemoryUtil.memAlloc(SIDE * SIDE * 8);
		try {
			for (int i = 0; i < SIDE * SIDE; i++) {
				data.putShort(i * 8, Float.floatToFloat16(from.level[i]));
				data.putShort(i * 8 + 2, Float.floatToFloat16(from.depth[i]));
				data.putShort(i * 8 + 4, Float.floatToFloat16(dist[i]));
				data.putShort(i * 8 + 6, Float.floatToFloat16((from.open[i] & 255) / 255.0F));
			}
			RenderSystem.getDevice().createCommandEncoder().writeToTexture(field, data, 0, 0, 0, 0, SIDE, SIDE);
		} finally {
			MemoryUtil.memFree(data);
		}
	}

	private static void writeJoin() {
		for (int i = 0; i < join.length; i++) joinBytes.put(i, (byte) Math.round(join[i] * 255));
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(joinTexture, joinBytes, 0, 0, 0, 0, SIDE, SIDE);
	}

	/**
	 * The water's height in the world, the join and the openness at a place, read as shore_at of surf.glsl does; false
	 * outside the window.
	 */
	static boolean sample(double x, double z, float[] out) {
		double u = x - originX, v = z - originZ;
		if (!uploaded || u < 1 || v < 1 || u > SIDE - 1 || v > SIDE - 1) return false;
		int own = Math.min((int) u, SIDE - 1) + Math.min((int) v, SIDE - 1) * SIDE;
		int column = Math.min((int) (u - 0.5), SIDE - 2), row = Math.min((int) (v - 0.5), SIDE - 2);
		double east = u - 0.5 - column, south = v - 0.5 - row;
		int at = column + row * SIDE;
		byte[] open = shown.survey.open;
		out[0] = shown.survey.level[own] + FILL;
		out[1] = (float) mix(mix(join[at], join[at + 1], east), mix(join[at + SIDE], join[at + SIDE + 1], east), south);
		out[2] = (float) (mix(mix(open[at] & 255, open[at + 1] & 255, east),
			mix(open[at + SIDE] & 255, open[at + SIDE + 1] & 255, east), south) / 255);
		return true;
	}

	private static double mix(double from, double to, double share) {
		return from + (to - from) * share;
	}

	/** For tests: block height of the water, depth, distance to the waterline and openness 0 to 1 at a column, or null. */
	public static float @Nullable [] probe(int x, int z) {
		if (!uploaded || shown == null) return null;
		int column = x - originX, row = z - originZ;
		if (column < 0 || row < 0 || column >= SIDE || row >= SIDE) return null;
		int i = column + row * SIDE;
		return new float[] {shown.survey.level[i], shown.survey.depth[i], shown.distance[i], (shown.survey.open[i] & 255) / 255.0F};
	}

	static boolean ready() {
		return uploaded;
	}

	static int originX() {
		return originX;
	}

	static int originZ() {
		return originZ;
	}

	static GpuTextureView view() {
		return fieldView;
	}

	static GpuTextureView joinView() {
		return joinView;
	}

	static GpuTextureView tintView() {
		return tintView;
	}
}
