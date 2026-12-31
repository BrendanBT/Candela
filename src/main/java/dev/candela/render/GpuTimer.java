package dev.candela.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.TimerQuery;
import com.mojang.renderpearl.api.commands.GpuQueryPool;
import com.mojang.renderpearl.api.commands.RenderPass;
import java.util.OptionalLong;

/** Measures how long a pass takes on the GPU. Off unless something asks for it. */
public final class GpuTimer {
	public static boolean enabled;
	/** Measures this one also while {@link #enabled} is off. */
	public boolean always;
	private TimerQuery query;
	private boolean running;
	private GpuQueryPool passPool;
	private boolean passWaiting;
	private double passMilliseconds;

	public void begin() {
		if (enabled || always) {
			if (this.query == null) {
				this.query = new TimerQuery();
			}
			if (this.query.getStatus() == TimerQuery.Status.NOT_RECORDING) {
				this.query.beginProfile();
				this.running = true;
			}
		}
	}

	public void end() {
		if (this.running) {
			this.query.endProfile();
			this.running = false;
		}
	}

	/** For work that is only part of a render pass. */
	public void begin(RenderPass pass) {
		if (!enabled) {
			return;
		}
		if (this.passPool == null) {
			this.passPool = RenderSystem.getDevice().createTimestampQueryPool(2);
		}
		if (this.passWaiting) {
			OptionalLong[] times = this.passPool.getValues(0, 2);
			if (times[0].isEmpty() || times[1].isEmpty()) {
				return;
			}
			this.passMilliseconds = (times[1].getAsLong() - times[0].getAsLong()) * (double) RenderSystem.getDevice().getDeviceInfo().timestampPeriod() / 1.0E6;
			this.passWaiting = false;
		}
		pass.writeTimestamp(this.passPool, 0);
		this.running = true;
	}

	public void end(RenderPass pass) {
		if (this.running) {
			pass.writeTimestamp(this.passPool, 1);
			this.running = false;
			this.passWaiting = true;
		}
	}

	public double milliseconds() {
		if (this.passPool != null) {
			return this.passMilliseconds;
		}
		return this.query == null ? 0.0 : this.query.get() / 1.0E6;
	}
}
