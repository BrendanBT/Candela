package dev.candela;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceType;
import dev.candela.gpu.GpuCapabilities;
import dev.candela.rt.RayTracer;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import org.jspecify.annotations.Nullable;

/** Everything that can be switched off and has quality levels. Starts at what suits the hardware. */
public enum Feature {
	GOD_RAYS(Quality.ULTRA, Quality.LOW, Quality.HIGH),
	WEATHER(Quality.ULTRA, Quality.LOW, Quality.MEDIUM),
	UNDERWATER_PARTICLES(Quality.ULTRA, Quality.LOW, Quality.MEDIUM),
	PARTICLES(Quality.ULTRA, Quality.LOW, Quality.MEDIUM),
	SHADOWS(Quality.ULTRA, Quality.LOW, Quality.HIGH),
	PLANT_SHADOWS(Quality.HIGH, Quality.LOW, Quality.HIGH),
	BLOCK_SHADOWS(Quality.HIGH, Quality.LOW, Quality.HIGH),
	MOB_SHADOWS(Quality.HIGH, Quality.LOW, Quality.HIGH),
	PLAYER_SHADOWS(Quality.HIGH, Quality.LOW, Quality.HIGH),
	OBJECT_SHADOWS(Quality.HIGH, Quality.OFF, Quality.MEDIUM),
	AO(Quality.HIGH, Quality.LOW, Quality.MEDIUM),
	VOLUMETRIC_QUALITY(Quality.ULTRA, Quality.LOW, Quality.MEDIUM),
	PARALLAX(Quality.ULTRA, Quality.OFF, Quality.MEDIUM),
	CLOUDS(Quality.ULTRA, Quality.LOW, Quality.HIGH),
	RAIN(Quality.ULTRA, Quality.LOW, Quality.MEDIUM),
	GI(Quality.HIGH, Quality.LOW, Quality.MEDIUM),
	TORCH_LIGHTS(Quality.HIGH, Quality.MEDIUM, Quality.HIGH),
	WATER(Quality.ULTRA, Quality.LOW, Quality.HIGH),
	RT_SHADOWS(Quality.HIGH, Quality.OFF, Quality.OFF),
	RT_AO(Quality.HIGH, Quality.OFF, Quality.OFF),
	RT_GI(Quality.HIGH, Quality.OFF, Quality.OFF),
	RT_LIGHTS(Quality.HIGH, Quality.OFF, Quality.OFF),
	RT_REFLECTIONS(Quality.HIGH, Quality.OFF, Quality.OFF),
	PT_LIGHTS(Quality.HIGH, Quality.OFF, Quality.OFF),
	BLOOM_QUALITY(Quality.ULTRA, Quality.OFF, Quality.HIGH),
	PATH_TRACING(Quality.HIGH, Quality.OFF, Quality.OFF);

	private final Quality highest;
	private final Quality integrated;
	private final Quality discrete;
	private @Nullable Quality chosen;

	Feature(Quality highest, Quality integrated, Quality discrete) {
		this.highest = highest;
		this.integrated = integrated;
		this.discrete = discrete;
	}

	public String key() {
		return this.name().toLowerCase(Locale.ROOT);
	}

	public List<Quality> levels() {
		return List.of(Quality.values()).subList(0, this.highest.ordinal() + 1);
	}

	/** The saved choice survives a temporary override, including a restart. */
	public Quality selected() {
		if (this.chosen == null) {
			this.chosen = this == VOLUMETRIC_QUALITY ? GpuCapabilities.detect().volumetricQuality()
				: RenderSystem.getDevice().getDeviceInfo().type() == DeviceType.DISCRETE ? this.discrete : this.integrated;
		}
		return this.chosen;
	}

	/** Only terrain is in the ray scene. Moving entities still need their own shadow map. */
	public @Nullable Feature overriddenBy() {
		switch (this) {
			case SHADOWS, PLANT_SHADOWS, BLOCK_SHADOWS, AO, GI, TORCH_LIGHTS,
					RT_SHADOWS, RT_AO, RT_GI, RT_LIGHTS, RT_REFLECTIONS, PT_LIGHTS -> {
				if (!RayTracer.supported()) return null;
				if (PATH_TRACING.selected() != Quality.OFF) return PATH_TRACING;
			}
			default -> { return null; }
		}
		if ((this == TORCH_LIGHTS || this == RT_LIGHTS) && PT_LIGHTS.selected() != Quality.OFF) return PT_LIGHTS;
		Feature replacement = switch (this) {
			case SHADOWS, PLANT_SHADOWS, BLOCK_SHADOWS -> RT_SHADOWS;
			case GI -> RT_GI;
			case AO -> RT_AO;
			case TORCH_LIGHTS -> RT_LIGHTS;
			default -> null;
		};
		return replacement != null && replacement.selected() != Quality.OFF ? replacement : null;
	}

	public Quality get() {
		return overriddenBy() == null ? selected() : Quality.OFF;
	}

	public boolean on() {
		return this.get() != Quality.OFF;
	}

	/** 0 is off, 1 is low. */
	public int level() {
		return this.get().ordinal();
	}

	/** Null goes back to what suits the hardware. */
	public void set(@Nullable Quality quality) {
		this.chosen = quality;
	}

	void load(Properties file) {
		String name = file.getProperty(this.key(), "auto").trim().toUpperCase(Locale.ROOT);
		this.chosen = null;
		for (Quality level : this.levels()) {
			if (level.name().equals(name)) {
				this.chosen = level;
			}
		}
	}

	void save(Properties file) {
		file.setProperty(this.key(), this.chosen == null ? "auto" : this.chosen.name().toLowerCase(Locale.ROOT));
	}
}
