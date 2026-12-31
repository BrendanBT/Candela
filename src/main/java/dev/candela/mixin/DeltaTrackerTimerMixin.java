package dev.candela.mixin;

import dev.candela.Settings;
import it.unimi.dsi.fastutil.floats.FloatUnaryOperator;
import net.minecraft.client.DeltaTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Uses nanosecond precision for frame deltas so 120+ FPS movement and camera rotation do not quantize to integer ms. */
@Mixin(DeltaTracker.Timer.class)
abstract class DeltaTrackerTimerMixin {
	@Shadow private float deltaTicks;
	@Shadow private float deltaTickResidual;
	@Shadow private float realtimeDeltaTicks;
	@Shadow private long lastMs;
	@Shadow private long lastUiMs;
	@Shadow @Final private float msPerTick;
	@Shadow @Final private FloatUnaryOperator targetMsptProvider;

	@Unique private long candela$lastGameNs;
	@Unique private long candela$lastUiNs;

	@Inject(method = "advanceGameTime", at = @At("HEAD"), cancellable = true)
	private void candela$preciseGameTime(long timeMillis, CallbackInfoReturnable<Integer> cir) {
		long nowNs = System.nanoTime();
		long msDiff = timeMillis - this.lastMs;
		float exactMs = this.candela$lastGameNs != 0L ? (nowNs - this.candela$lastGameNs) / 1_000_000.0F : (float) msDiff;
		this.candela$lastGameNs = nowNs;
		if (!Settings.enabled || exactMs < 0.0F || Math.abs(exactMs - (float) msDiff) > 2.5F) {
			return;
		}
		this.deltaTicks = exactMs / this.targetMsptProvider.apply(this.msPerTick);
		this.lastMs = timeMillis;
		this.deltaTickResidual += this.deltaTicks;
		int ticks = (int) this.deltaTickResidual;
		this.deltaTickResidual -= (float) ticks;
		cir.setReturnValue(ticks);
	}

	@Inject(method = "advanceRealTime", at = @At("HEAD"), cancellable = true)
	private void candela$preciseRealTime(long timeMillis, CallbackInfo ci) {
		long nowNs = System.nanoTime();
		long msDiff = timeMillis - this.lastUiMs;
		float exactMs = this.candela$lastUiNs != 0L ? (nowNs - this.candela$lastUiNs) / 1_000_000.0F : (float) msDiff;
		this.candela$lastUiNs = nowNs;
		if (!Settings.enabled || exactMs < 0.0F || Math.abs(exactMs - (float) msDiff) > 2.5F) {
			return;
		}
		this.realtimeDeltaTicks = exactMs / this.msPerTick;
		this.lastUiMs = timeMillis;
		ci.cancel();
	}
}
