package dev.candela.weather.cloud;

import org.jspecify.annotations.Nullable;

/** One deck as it stands on the render thread: its buffers, what they show and what is on its way. */
final class CloudDeckState {
	final CloudLayer layer;
	final CloudPass pass = new CloudPass();
	CloudBuild.@Nullable Built shown, arriving;
	long requested;
	boolean bothSides, visible;

	CloudDeckState(CloudLayer layer) {
		this.layer = layer;
	}

	void release() {
		visible = false;
		shown = arriving = null;
		if (pass.allocated()) pass.release();
	}
}
