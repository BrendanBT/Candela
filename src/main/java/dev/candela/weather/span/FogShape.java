package dev.candela.weather.span;

import dev.candela.weather.model.Curves;
import dev.candela.weather.model.Moment;

/**
 * Cloud on the ground at one place: valley and radiation fog of the night, which lifts after sunrise into low cloud and
 * breaks up; fog wherever the ground air is saturated; and cloud on peaks that reach above the base. Reused.
 */
final class FogShape {
	/** 0..1 share of places that have it, and how thick it is there. */
	double cover;
	double density;
	double baseY;
	double topY;

	/** {@code field} must have been sought to the place. */
	void at(ColumnField field, Moment moment, double groundY) {
		double time = Math.floorMod(moment.dayTime(), 24000L);
		// Time since 16000, when night cooling starts to tell.
		double night = Math.floorMod(moment.dayTime() - 16000, 24000L);
		double remembered = Curves.smooth(0, 6000, night) * (1 - Curves.smooth(12000, 14000, night));
		double rain = field.get(ColumnField.RAIN);
		double wet = 1 - rain;
		double spread = field.get(ColumnField.GROUND_SPREAD);
		double saturated = Curves.smooth(1.2, 0.1, spread);
		// The morning sun burns the night's fog off, unless the air is saturated.
		double burnt = time < 12000 ? Curves.smooth(500, 3000, time) * (1 - saturated) : 0;
		double dawn = field.get(ColumnField.FOG) * remembered * wet * (1 - burnt);
		// After sunrise the base comes off the ground with the widening spread.
		double sunUp = time < 12000 ? Curves.smooth(0, 3000, time) : 0;
		double lifted = sunUp * (22 + 3 * Math.min(6, spread));
		double pooled = Math.max(field.get(ColumnField.SURROUNDING_Y), groundY) - 4 + 14 * dawn;
		baseY = groundY + lifted;
		topY = Math.max(pooled, groundY + 5 + 7 * Math.max(dawn, saturated)) + 0.7 * lifted;
		double hollow = field.get(ColumnField.HOLLOW);
		cover = Math.max(dawn * (0.55 + 0.45 * hollow), saturated * 0.9);
		// Falling rain leaves only a thin mist on saturated ground, so the holes in a rain sky stay holes.
		density = (0.35 + 0.45 * Math.max(dawn, saturated)) * (1 - 0.4 * sunUp) * (1 - 0.75 * rain);
		double bank = field.get(ColumnField.FOG_BANK);
		cover = Math.max(cover, bank);
		density += Math.max(0, 0.6 - density) * bank;
		baseY += (groundY - baseY) * bank;
		topY = Math.max(topY, groundY + 22 * bank);
		hill(field, groundY);
	}

	private void hill(ColumnField field, double groundY) {
		// The free air's base, as for the column's hill cloud: a cooled, saturated ground makes fog, which lifts.
		double above = groundY - field.get(ColumnField.AIR_BASE);
		// A peak above the base is in cloud; air forced up the slope thickens it.
		double amount = Curves.smooth(-4, 14, above) * (0.75 + 0.25 * Curves.smooth(0.05, 0.4, field.get(ColumnField.LIFT)));
		// A peak in the cloud stays in it, whatever the valley fog is doing.
		if (amount <= 0.3) return;
		cover = Math.max(cover, amount);
		density = 0.6;
		baseY = groundY;
		topY = groundY + 14;
	}
}
