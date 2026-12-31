package dev.candela.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import dev.candela.weather.LocalWeather;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.local.LocalWind;
import dev.candela.weather.wind.FixedWind;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * What the waves take from the wind, written at the end of the lighting block: direction, sea state, gust travel, the
 * wave clock and a coarse grid of shelter and open water around the camera. Time is integrated here, so a change of wind
 * speed or direction never moves a wave that is already there.
 */
public final class WaveWind {
	/** For tests: "sea,angle" used instead of the weather; sea 0 to 2, angle in radians from +X towards +Z. */
	public static final String WIND_PROPERTY = "candela.waveWind";
	/** For tests: stops the wave clock at this many seconds. */
	public static final String CLOCK_PROPERTY = "candela.waveClock";
	/** For tests: follow the wind at once. */
	public static final String SNAP_PROPERTY = "candela.waveSnap";
	private static final int SIDE = 32, CELLS = SIDE * SIDE;
	static final int VECTORS = 2 + CELLS / 8;
	private static final int[] PACKED = new int[CELLS / 2];
	private static WeakReference<ClientLevel> world = new WeakReference<>(null);
	private static int packedX, packedZ;
	private static long packedTime, last;
	private static double clock, driftX, driftZ, sea, angle, gust;

	private WaveWind() {
	}

	/** 0 still to 2 storm, eased. */
	public static float sea() {
		return (float) sea;
	}

	/** Where the wind blows towards, radians from +X towards +Z, eased. */
	public static float angle() {
		return (float) angle;
	}

	/** The wave clock in seconds, wrapped hourly. */
	public static float clock() {
		return (float) clock;
	}

	static void write(Std140Builder out, ClientLevel level, Vec3 eye) {
		long now = System.nanoTime();
		double step = Math.min((now - last) * 1.0e-9, 0.1);
		last = now;
		boolean fresh = !world.refersTo(level);
		if (fresh) {
			world = new WeakReference<>(level);
			packedTime = Long.MIN_VALUE;
		}
		follow(level, step, fresh || Boolean.getBoolean(SNAP_PROPERTY));
		String stopped = System.getProperty(CLOCK_PROPERTY);
		if (stopped != null) {
			clock = Double.parseDouble(stopped);
			driftX = driftZ = 0.0;
		} else {
			clock = (clock + step * (0.75 + 0.35 * sea)) % 3600.0;
			double speed = (1.0 + 2.5 * sea) * step;
			driftX = (driftX + Math.cos(angle) * speed + 512.0) % 512.0;
			driftZ = (driftZ + Math.sin(angle) * speed + 512.0) % 512.0;
		}
		int cx = (int) Math.floor(eye.x / 4.0), cz = (int) Math.floor(eye.z / 4.0);
		// The columns fill over a few ticks and change with the world.
		if (cx != packedX || cz != packedZ || level.getGameTime() / 5 != packedTime) {
			packedX = cx;
			packedZ = cz;
			packedTime = level.getGameTime() / 5;
			pack(cx, cz);
		}
		out.putVec4((float) Math.cos(angle), (float) Math.sin(angle), (float) sea, (float) gust);
		out.putVec4((float) driftX, (float) driftZ, (float) clock, 1.0F);
		for (int i = 0; i < PACKED.length; i += 4) {
			out.putIVec4(PACKED[i], PACKED[i + 1], PACKED[i + 2], PACKED[i + 3]);
		}
	}

	/** Eases towards the weather's wind, so that /weather or a jump in game time cannot snap the water. */
	private static void follow(ClientLevel level, double step, boolean snap) {
		double wantSea = 0.5, wantAngle = angle, wantGust = 0.4;
		String fixed = System.getProperty(WIND_PROPERTY);
		SkyWind wind = LocalWeather.wind();
		if (fixed != null) {
			String[] parts = fixed.split(",");
			wantSea = Double.parseDouble(parts[0]);
			wantAngle = Double.parseDouble(parts[1]);
		} else if (wind != null) {
			double ticks = level.getGameTime();
			FixedWind.Velocity steady = FixedWind.get();
			double rain = level.getRainLevel(1), thunder = level.getThunderLevel(1);
			wantSea = Math.clamp(Math.clamp(((steady != null ? Math.hypot(steady.x(), steady.z()) : wind.speed(WindLayer.LOW, ticks)) - 2.5) / 4.0, 0.0, 1.0) + 0.35 * rain + 0.75 * thunder, 0.0, 2.0);
			wantAngle = steady != null ? Math.atan2(steady.z(), steady.x()) : wind.direction(WindLayer.LOW, ticks);
			wantGust = wind.gustiness(WindLayer.LOW, ticks, Math.max(0.5 * rain, thunder));
		}
		double share = snap ? 1.0 : 1.0 - Math.exp(-step / 3.0);
		sea += (wantSea - sea) * share;
		gust += (wantGust - gust) * share;
		angle = Math.IEEEremainder(angle + Math.IEEEremainder(wantAngle - angle, Math.PI * 2.0) * share, Math.PI * 2.0);
	}

	/** Each 4-block cell from the local wind's columns. Unknown is open water under an open sky. */
	private static void pack(int cx, int cz) {
		Arrays.fill(PACKED, 0);
		for (int i = 0; i < CELLS; i++) {
			int x = cx - SIDE / 2 + i % SIDE, z = cz - SIDE / 2 + i / SIDE;
			int bits = 0xF000;
			float top = LocalWind.columnTop(x * 4 + 2, z * 4 + 2);
			if (!Float.isNaN(top)) {
				int open = (int) Math.round(LocalWind.openWater(x * 4 + 2, z * 4 + 2) * 15.0);
				bits = Math.clamp((int) top + 2048, 0, 4095) | open << 12;
			}
			int slot = (x & SIDE - 1) + (z & SIDE - 1) * SIDE;
			PACKED[slot >> 1] |= bits << (slot & 1) * 16;
		}
	}
}
