package dev.candela.weather.cave;

import dev.candela.weather.ClimateSnapshot;
import dev.candela.weather.SkyWind;
import dev.candela.weather.local.LocalWind;
import dev.candela.weather.model.AirOptics;
import dev.candela.weather.model.Column;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.Ground;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Outlook;
import dev.candela.weather.model.Sources;
import org.jetbrains.annotations.Nullable;

/** The weather model at one place, from seed, climate and time only, so no graphics setting changes it. */
final class OutsideModel {
	/** Ticks over which the pressure's change is taken. */
	private static final int PAST = 1200;

	/** What the client thread hands over: the time is the weather's clock, the ground wind that before the land. */
	record Input(long seed, @Nullable SkyWind wind, ClimateSnapshot climate, long gameTime, long dayTime, float rain, float thunder,
			double x, double z, double groundX, double groundZ) {
	}

	private OutsideModel() {
	}

	static Outside at(Input in) {
		if (in.wind() == null) return Outside.MILD;
		ColumnBuilder builder = new ColumnBuilder(new Sources(in.seed(), in.wind(), ground(in.climate()), Outlook.UNKNOWN, null));
		Column now = new Column(), past = new Column();
		builder.fill(now, new Moment(in.gameTime(), in.dayTime(), in.rain(), in.thunder()), in.x(), in.z());
		builder.fill(past, new Moment(in.gameTime() - PAST, in.dayTime() - PAST, in.rain(), in.thunder()), in.x(), in.z());
		double[] wind = new double[2];
		LocalWind.broad(in.climate(), in.x(), in.z(), in.groundX(), in.groundZ(), Math.floorMod(in.dayTime(), 24000), 1 - in.rain(), wind);
		double t = now.temperature[Column.SURFACE];
		return new Outside(t, AirOptics.humidity(t, now.dewPoint[Column.SURFACE]), wind[0], wind[1],
			(now.pressure - past.pressure) / (PAST / 20.0));
	}

	private static Ground ground(ClimateSnapshot climate) {
		return new Ground() {
			@Override
			public double height(double x, double z) {
				return climate.height(x, z);
			}

			@Override
			public double temperature(double x, double z) {
				return climate.temperature(x, z);
			}

			@Override
			public double downfall(double x, double z) {
				return climate.downfall(x, z);
			}

			@Override
			public double water(double x, double z) {
				return climate.water(x, z);
			}

			@Override
			public boolean climate(double x, double z, float[] out) {
				return climate.climate(x, z, out);
			}

			@Override
			public double forest(double x, double z) {
				return 0;
			}
		};
	}
}
