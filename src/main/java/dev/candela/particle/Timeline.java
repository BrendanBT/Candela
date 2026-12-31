package dev.candela.particle;

import java.lang.ref.WeakReference;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** When to step, how far, and from where positions are counted: the rules for pause, low frame rates, jumps and new worlds. */
final class Timeline {
	/** Longest single step, and the most time one frame may cover. */
	static final double STEP = 0.05;
	static final double MOST = 0.1;
	private static final double JUMP = 32.0;
	private static final double REBASE = 64.0;

	private WeakReference<ClientLevel> world = new WeakReference<>(null);
	private Vec3 lastEye = Vec3.ZERO;
	private double lastTime;

	/** Positions are held from here, so floats stay fine far from the world's middle. */
	int originX, originY, originZ;
	int shiftX, shiftY, shiftZ;
	/** Seconds to move this frame, split into {@link #steps}. */
	double dt;
	int steps;
	/** Everything alive is to be thrown away. */
	boolean clear;

	void restart() {
		this.world = new WeakReference<>(null);
	}

	void advance(ClientLevel level, Vec3 eye, double seconds) {
		this.clear = !this.world.refersTo(level) || eye.distanceToSqr(this.lastEye) > JUMP * JUMP;
		this.dt = this.clear ? 0.0 : Math.clamp(seconds - this.lastTime, 0.0, MOST);
		this.steps = this.dt > STEP + 1.0e-6 ? 2 : 1;
		this.shiftX = this.shiftY = this.shiftZ = 0;
		if (this.clear || Math.abs(eye.x - this.originX) > REBASE || Math.abs(eye.y - this.originY) > REBASE || Math.abs(eye.z - this.originZ) > REBASE) {
			int x = block(eye.x), y = block(eye.y), z = block(eye.z);
			if (!this.clear) {
				this.shiftX = x - this.originX;
				this.shiftY = y - this.originY;
				this.shiftZ = z - this.originZ;
			}
			this.originX = x;
			this.originY = y;
			this.originZ = z;
		}
		if (!this.world.refersTo(level)) this.world = new WeakReference<>(level);
		this.lastEye = eye;
		this.lastTime = seconds;
	}

	private static int block(double value) {
		return (int) Math.floor(value / 16.0) * 16;
	}
}
