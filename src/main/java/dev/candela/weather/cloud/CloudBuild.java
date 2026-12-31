package dev.candela.weather.cloud;

import dev.candela.weather.WeatherMap;
import dev.candela.weather.SkyWind;

/** One rebuild of a deck: what it is built from, and the work, which runs on any thread. */
record CloudBuild(CloudLayer layer, CloudQuality quality, long seed, SkyWind wind, WeatherMap from, WeatherMap to, double time,
		int hubX, int hubZ, int radius, boolean flat, CloudKind[] only) {
	/** The first grid holds the camera: the fine one when the level has one. */
	record Built(CloudBuild from, CloudPattern.Grid[] grids, CloudMesher.Mesh mesh, double milliseconds) {
	}

	/** Blocks per far cell of a deck. */
	static int cell(CloudLayer layer, CloudQuality quality) {
		return layer == CloudLayer.LOW ? CloudPattern.BASE_CELL : quality.upper();
	}

	/** Null when nothing differs from what is shown. */
	Built run(Built shown) {
		long start = System.nanoTime();
		double offsetX = wind.offsetX(layer.wind(), time), offsetZ = wind.offsetZ(layer.wind(), time);
		// Far enough ahead, the slow swings no longer matter: the usual direction of this wind.
		double angle = Math.atan2(wind.offsetZ(layer.wind(), 1.0e9), wind.offsetX(layer.wind(), 1.0e9));
		CloudPattern.Sky sky = new CloudPattern.Sky() {
			private float at(int channel, double x, double z) {
				return WeatherMap.blend(from, to, time, channel, x, z);
			}

			@Override
			public float cover(double x, double z) {
				return at(WeatherMap.LOW, x, z);
			}

			@Override
			public float mid(double x, double z) {
				return at(WeatherMap.MID, x, z);
			}

			@Override
			public float high(double x, double z) {
				return at(WeatherMap.HIGH, x, z);
			}

			@Override
			public float type(double x, double z) {
				return at(WeatherMap.TYPE, x, z);
			}

			@Override
			public float density(double x, double z) {
				return at(WeatherMap.DENSITY, x, z);
			}

			@Override
			public float precipitation(double x, double z) {
				return at(WeatherMap.PRECIPITATION, x, z);
			}
		};
		int coarse = cell(layer, quality);
		int scale = layer == CloudLayer.LOW && !flat ? coarse / quality.cell() : 1;
		int near = scale > 1 ? Math.min(quality.near(), radius) : 0;
		CloudPattern.Grid[] grids = new CloudPattern.Grid[near > 0 ? 2 : 1];
		CloudPattern.Area far = new CloudPattern.Area(hubX, hubZ, radius, coarse, hubX, hubZ, near, false);
		if (near > 0) {
			CloudPattern.Area fine = new CloudPattern.Area(hubX * scale, hubZ * scale, (near + 1) * scale, coarse / scale, hubX, hubZ, near,
				true);
			grids[0] = CloudPattern.build(layer, quality, seed, sky, offsetX, offsetZ, time, fine, flat, angle, only);
		}
		grids[grids.length - 1] = CloudPattern.build(layer, quality, seed, sky, offsetX, offsetZ, time, far, flat, angle, only);
		// Another level or choice of kinds counts as new even if it looks the same, or it would be asked for for ever.
		if (shown != null && shown.from.quality == quality && shown.from.only == only && same(shown.grids, grids)) return null;
		CloudMesher.Mesh mesh = CloudMesher.mesh(quality.shade(), grids);
		return new Built(this, grids, mesh, (System.nanoTime() - start) / 1.0e6);
	}

	private static boolean same(CloudPattern.Grid[] a, CloudPattern.Grid[] b) {
		if (a.length != b.length) return false;
		for (int i = 0; i < a.length; i++) {
			if (!a[i].sameAs(b[i])) return false;
		}
		return true;
	}
}
