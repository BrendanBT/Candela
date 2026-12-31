package dev.candela.weather.model;

import dev.candela.weather.WeatherNoise;
import dev.candela.weather.WindLayer;

/**
 * Thermal cells on a lattice that drifts with the low wind. Each slot lives one cell after another, and everything
 * about a cell follows from the slot, the period and the air where it was born and where it is, so nothing is stored.
 * Holds scratch space: one per thread.
 */
public final class Cells {
	/** Told of every living cell; the state is overwritten by the next. */
	public interface Visitor {
		void cell(CellState cell);

		/** A row of the lattice is done. */
		default void row() {
		}
	}

	private static final int SPACING = 160;
	/** No cloud reaches farther than this from its centre. */
	public static final int REACH = 700;
	private static final int SHORTEST = 4800;
	private static final int LONGEST = 30000;

	private final ColumnBuilder builder;
	private final Column born = new Column();
	private final Column here = new Column();
	private final Parcel parcel = new Parcel();
	private final CellState cell = new CellState();
	private final CellState past = new CellState();
	private final Column then = new Column();
	/** Ages a cell's rain is looked back at, a tenth of its life apart, and what each found. */
	private static final double NODE = 0.1;
	private final LongTable looked = new LongTable();
	public Cells(ColumnBuilder builder) {
		this.builder = builder;
	}

	/** Every cell that could touch the rectangle. */
	public void visit(Moment moment, double minX, double minZ, double maxX, double maxZ, Visitor visitor) {
		looked.age();
		double driftX = sources().wind().offsetX(WindLayer.LOW, moment.gameTime());
		double driftZ = sources().wind().offsetZ(WindLayer.LOW, moment.gameTime());
		int fromX = (int) Math.floor((minX - REACH - driftX) / SPACING);
		int toX = (int) Math.floor((maxX + REACH - driftX) / SPACING);
		int fromZ = (int) Math.floor((minZ - REACH - driftZ) / SPACING);
		int toZ = (int) Math.floor((maxZ + REACH - driftZ) / SPACING);
		for (int j = fromZ; j <= toZ; j++) {
			for (int i = fromX; i <= toX; i++) {
				if (slot(moment, i, j, driftX, driftZ)) visitor.cell(cell);
			}
			visitor.row();
		}
	}

	private Sources sources() {
		return builder.sources();
	}

	private boolean slot(Moment moment, int i, int j, double driftX, double driftZ) {
		long slot = WeatherNoise.hash(sources().seed() ^ 0x43454C4CL, i, j);
		long period = SHORTEST + (long) (random(slot, 1) * (LONGEST - SHORTEST));
		long shifted = moment.gameTime() + (long) (random(slot, 2) * period);
		long turn = Math.floorDiv(shifted, period);
		long age = shifted - turn * period;
		long id = WeatherNoise.hash(slot, turn, 1);
		long life = (long) (period * (0.65 + 0.35 * random(id, 3)));
		if (age >= life) return false;
		long birth = moment.gameTime() - age;
		double airX = (i + random(id, 4)) * SPACING, airZ = (j + random(id, 5)) * SPACING;
		builder.fill(born, birth, moment.dayTime() - age, moment.rain(), moment.thunder(),
				airX + sources().wind().offsetX(WindLayer.LOW, birth), airZ + sources().wind().offsetZ(WindLayer.LOW, birth));
		// Where the simulation decides, a cell's rain and thunder are those of the air it was born in.
		Moment own = sources().deciding()
				? new Moment(moment.gameTime(), moment.dayTime(), (float) born.rain, (float) born.thunder) : moment;
		cell.x = airX + driftX;
		cell.z = airZ + driftZ;
		builder.fill(here, own, cell.x, cell.z);
		// Land that swells heaps also wakes some that the air alone would have left unborn.
		double vigour = Curves.smooth(0, 0.25, forcing(born, own) + 0.4 * Math.max(0, here.heapLand - 1.5) - random(id, 6));
		if (born.measured) vigour *= born.heapShare;
		if (vigour <= 0) return false;
		cell.id = id;
		cell.age = (double) age / life;
		grow(own, id, vigour, age / 20.0, birth, life);
		return cell.density > 0.01 || cell.anvilDensity > 0.01;
	}

	/** 0..1.3: how readily the ground under a newborn cell throws up bubbles that reach their dew point. */
	private static double forcing(Column column, Moment moment) {
		double ground = column.altitude[Column.SURFACE];
		double spread = column.condensation - ground;
		// Very dry air: the bubbles mix away before they saturate.
		double wetEnough = 1 - Curves.smooth(1400, 2800, spread);
		double heating = column.heating;
		double warmWater = 0.3 * Curves.smooth(0.5, 1, column.moisture);
		double forced = 0.7 * column.lift + 0.2 * column.upslope + 0.15 * moment.rain() + 0.15 * moment.thunder();
		double damp = 0.25 * (column.moisture - 0.35);
		double stable = 0.35 * Math.max(0, column.pressure);
		return Math.max(0, (heating + warmWater + damp + forced - stable) * wetEnough * (1 - 0.85 * column.shadow * (1 - Curves.smooth(0, 0.6, column.rain))));
	}

	private void grow(Moment moment, long id, double vigour, double ageSeconds, long birth, long life) {
		double base = rise(here, moment, id, cell);
		double strength = random(id, 8);
		double excess = excess(moment, strength * strength);
		double depth = parcel.top - base;
		Life.shape(cell, parcel, base, radius(id, depth), vigour);
		double full = showers(cell, here, depth);
		lean(base, parcel.top, ageSeconds);
		// The land it stands over now fades or swells it, wherever it was born.
		cell.density = Math.min(1, cell.density * here.heapLand);
		cell.radius *= Math.clamp(1 + 0.6 * (here.heapLand - 1), 0.6, 1.6);
		cell.rain = moment.rain() * full;
		cell.baseTemperature = here.temperatureAt(base);
		cell.depth = Heights.metres(cell.topY) - Heights.metres(cell.baseY);
		soak(moment, id, vigour, birth, life, excess);
	}

	/** Fills and empties the cell. The spells say when it rained on it, so it stays thin after the rain stops. */
	private void soak(Moment moment, long id, double vigour, long birth, long life, double excess) {
		float rain = moment.rain();
		Front front = builder.front;
		// Only storm towers hold their water against their rain.
		cell.updraft = Curves.smooth(2.2, 4, excess) * moment.thunder();
		// Every cloud in a spell of rain loses water, also one whose own shower the evening air has ended.
		if (front.known) {
			cell.water.cell(cell.age, (double) (front.began - birth) / life, (double) (front.ended - birth) / life,
					(double) (front.earlierBegan - birth) / life, (double) (front.earlierEnded - birth) / life,
					cell.updraft, 1, cell.erosion, rained(moment, id, vigour, birth, life));
		} else {
			cell.water.cell(cell.age, 0, rain > 0 ? cell.age : 0, 0, 0, cell.updraft, rain, cell.erosion,
					rain > 0 ? rained(moment, id, vigour, birth, life) : 0);
		}
	}

	/**
	 * Rain rate times share of life that has fallen out of the cell: the rain it had where it was at ages a tenth
	 * apart, and has now. A place looked at once is remembered.
	 */
	private double rained(Moment moment, long id, double vigour, long birth, long life) {
		// The spells are copied out first: filling an older column moves the front to that time.
		Front front = builder.front;
		boolean known = front.known;
		long began = front.began, ended = front.ended, earlierBegan = front.earlierBegan, earlierEnded = front.earlierEnded;
		double total = 0, before = 0, at = 0;
		for (int node = 1; node * NODE < cell.age; node++) {
			double age = node * NODE;
			long time = birth + (long) (age * life);
			boolean wet = !known || time >= began && time < ended || time >= earlierBegan && time < earlierEnded;
			double rate = wet ? potential(moment, id, vigour, node, age, birth, life) * (known ? 1 : moment.rain()) : 0;
			total += 0.5 * (before + counted(rate, age)) * (age - at);
			before = counted(rate, age);
			at = age;
		}
		return total + 0.5 * (before + counted(cell.rain, cell.age)) * (cell.age - at);
	}

	/** A cloud still filling loses nothing to its first drops. */
	private static double counted(double rate, double age) {
		return rate * Curves.smooth(0.15, 0.25, age);
	}

	/** Rain rate the cell had at an earlier age, were it raining then. */
	private double potential(Moment moment, long id, double vigour, int node, double age, long birth, long life) {
		long key = WeatherNoise.mix(id + node * 0x632BE59BD9B4E019L);
		int slot = looked.find(key);
		if (slot >= 0) return Double.longBitsToDouble(looked.values[slot]);
		long ticks = (long) (age * life), time = birth + ticks;
		long dayTime = moment.dayTime() - (moment.gameTime() - time);
		double x = cell.x + sources().wind().offsetX(WindLayer.LOW, time) - sources().wind().offsetX(WindLayer.LOW, moment.gameTime());
		double z = cell.z + sources().wind().offsetZ(WindLayer.LOW, time) - sources().wind().offsetZ(WindLayer.LOW, moment.gameTime());
		builder.fill(then, new Moment(time, dayTime, 1, moment.thunder()), x, z);
		past.id = id;
		past.age = age;
		double base = rise(then, moment, id, past);
		Life.shape(past, parcel, base, radius(id, parcel.top - base), vigour);
		double rate = showers(past, then, parcel.top - base);
		slot = looked.add(key);
		// Kept at float precision, as the frames are.
		looked.values[slot] = Double.doubleToRawLongBits((float) rate);
		return rate;
	}

	/** Sends the cell's bubble up through a column; the base it left from, in metres. */
	private double rise(Column column, Moment moment, long id, CellState state) {
		double ground = column.altitude[Column.SURFACE];
		double base = Math.max(ground + 80, column.condensation + 320 * (random(id, 7) - 0.5));
		double strength = random(id, 8);
		// Only the strongest few bubbles of a thunderstorm become towers with anvils.
		double storm = strength * strength;
		double excess = excess(moment, storm);
		double instability = Math.clamp((column.temperature[Column.FREE] - column.temperature[Column.UPPER]) * 1000
				/ (column.altitude[Column.UPPER] - column.altitude[Column.FREE]) - 6, 0, 2);
		double lapse = 7.8 - 0.55 * instability - 1.4 * moment.thunder() * storm - 0.5 * column.moisture;
		parcel.rise(column, base, excess, lapse);
		return base;
	}

	private double excess(Moment moment, double storm) {
		return 0.2 + 2.5 * storm * born.heating + 4 * moment.thunder() * storm * storm + born.lift;
	}

	private static double radius(long id, double depth) {
		return (32 + 90 * random(id, 9)) * (1 + Math.min(1, depth / 6000));
	}

	/** Dry air above adds to what age has torn off; the rain rate if it rains at full. */
	private static double showers(CellState state, Column column, double depth) {
		double dryness = Curves.smooth(5, 18, column.temperature[Column.CAP] - column.dewPoint[Column.CAP]);
		state.erosion = Math.min(1, state.erosion + 0.3 * dryness);
		return state.density * Curves.smooth(1200, 5000, depth) * (1 - state.erosion);
	}

	/** Each height drifts from the base by the wind difference over the cell's age, within reason. */
	private void lean(double base, double top, double ageSeconds) {
		double dx = (here.windXAt(top) - here.windXAt(base)) * ageSeconds * 0.12;
		double dz = (here.windZAt(top) - here.windZAt(base)) * ageSeconds * 0.12;
		double length = Math.sqrt(dx * dx + dz * dz);
		double limit = 1.5 * cell.radius;
		double keep = length > limit ? limit / length : 1;
		double height = Math.max(6, cell.topY - cell.baseY);
		cell.leanX = dx * keep / height;
		cell.leanZ = dz * keep / height;
		double jetX = here.windXAt(top) - here.windXAt(base), jetZ = here.windZAt(top) - here.windZAt(base);
		double jet = Math.sqrt(jetX * jetX + jetZ * jetZ);
		double downwind = jet > 1e-6 ? 0.6 * cell.anvilRadius * Curves.smooth(0.35, 0.9, cell.age) / jet : 0;
		cell.anvilX = cell.x + dx * keep + jetX * downwind;
		cell.anvilZ = cell.z + dz * keep + jetZ * downwind;
	}

	private static double random(long id, int index) {
		return (WeatherNoise.mix(id + index * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
	}
}
