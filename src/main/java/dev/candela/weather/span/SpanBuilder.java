package dev.candela.weather.span;

import dev.candela.weather.WeatherCosts;
import dev.candela.weather.WeatherCosts.Part;
import dev.candela.weather.WindLayer;
import dev.candela.weather.model.Cells;
import dev.candela.weather.model.ColumnBuilder;
import dev.candela.weather.model.Kind;
import dev.candela.weather.model.Moment;
import dev.candela.weather.model.Sources;

/** Builds keyframes of one size. Holds all scratch space: one per thread. */
public final class SpanBuilder {
	private final int side;
	private final Sources sources;
	private final ColumnField field;
	private final Cells cells;
	private final Sheets sheets;
	private final FogShape fog = new FogShape();
	private final CellStamp stamp = new CellStamp(this::pause);
	private Runnable between = () -> {
	};
	/** Time given away in the section being timed, and in the whole of the last build. */
	private long paused;
	private long pausedLast;
	private final NoiseCursor fogCoarse = new NoiseCursor();
	private final NoiseCursor fogFine = new NoiseCursor();
	private final short[] ground;

	public SpanBuilder(Sources sources, int side) {
		this.side = side;
		this.sources = sources;
		ColumnBuilder columns = new ColumnBuilder(sources);
		field = new ColumnField(columns, side * SpanMap.CELL);
		cells = new Cells(columns);
		sheets = new Sheets(sources);
		ground = new short[side * side];
	}

	public SkyFrame newFrame() {
		return new SkyFrame(new SpanMap(side), new AirField(field.side));
	}

	/**
	 * Has {@code pause} run between slices of a build, none of which is more than a few milliseconds of work: a whole
	 * keyframe would hold a core for too long at once. The frame is only handed on when whole.
	 */
	public void between(Runnable pause) {
		between = pause;
	}

	private void pause() {
		long start = System.nanoTime();
		between.run();
		paused += System.nanoTime() - start;
	}

	private long takePaused() {
		long spent = paused;
		paused = 0;
		return spent;
	}

	/** Time the last build spent paused. */
	public long pausedNanos() {
		return pausedLast;
	}

	/** Fills the frame with the sky of that moment around a place. */
	public void build(SkyFrame frame, Moment moment, double centreX, double centreZ) {
		SpanMap map = frame.spans();
		int originX = Math.floorDiv((int) Math.floor(centreX), SpanMap.CELL) - side / 2;
		int originZ = Math.floorDiv((int) Math.floor(centreZ), SpanMap.CELL) - side / 2;
		map.reset(originX, originZ, moment.gameTime());
		int minX = originX * SpanMap.CELL, minZ = originZ * SpanMap.CELL;
		long start = System.nanoTime();
		takePaused();
		field.fill(moment, minX, minZ);
		pause();
		long columnsPaused = takePaused();
		long filled = System.nanoTime();
		sheets.prepare(moment, field.stretchAngle(moment.gameTime()), field.front);
		ground(map);
		stamp.target(map, ground, field);
		double size = side * (double) SpanMap.CELL;
		cells.visit(moment, minX, minZ, minX + size, minZ + size, stamp);
		long visited = System.nanoTime();
		long cellsPaused = takePaused();
		sheets.cumulus.read(map);
		layers(map, moment);
		long layered = System.nanoTime();
		long sheetsPaused = takePaused();
		pause();
		long fillPaused = takePaused();
		frame.air().fill(field, map, moment);
		long stamped = stamp.takeNanos();
		WeatherCosts.add(Part.COLUMNS, filled - start - columnsPaused);
		WeatherCosts.add(Part.SHEETS, layered - visited - sheetsPaused);
		WeatherCosts.add(Part.CELLS, visited - filled - stamped - cellsPaused);
		WeatherCosts.add(Part.STAMP, stamped);
		WeatherCosts.add(Part.FILL, System.nanoTime() - layered - fillPaused);
		pausedLast = columnsPaused + sheetsPaused + cellsPaused + fillPaused;
	}

	/** The ground under every cell, which the cells and the sheets rest on. */
	private void ground(SpanMap map) {
		for (int row = 0; row < side; row++) {
			double z = (map.originZ() + row + 0.5) * SpanMap.CELL;
			for (int column = 0; column < side; column++) {
				ground[row * side + column] = (short) sources.ground().height((map.originX() + column + 0.5) * SpanMap.CELL, z);
			}
			if (row % 32 == 31) pause();
		}
	}

	/** The sheets and the fog, cell by cell. */
	private void layers(SpanMap map, Moment moment) {
		double driftX = sources.wind().offsetX(WindLayer.LOW, moment.gameTime()) * 0.3;
		double driftZ = sources.wind().offsetZ(WindLayer.LOW, moment.gameTime()) * 0.3;
		for (int row = 0; row < side; row++) {
			double z = (map.originZ() + row + 0.5) * SpanMap.CELL;
			for (int column = 0; column < side; column++) {
				double x = (map.originX() + column + 0.5) * SpanMap.CELL;
				int cell = row * side + column;
				field.seek(x, z);
				fog(map, moment, cell, x - driftX, z - driftZ);
				sheets.add(map, cell, field, x, z, ground[cell]);
				sheets.rain(map, cell, field, x, z);
			}
			if (row % 32 == 31) pause();
		}
	}

	private void fog(SpanMap map, Moment moment, int cell, double u, double v) {
		fog.at(field, moment, ground[cell]);
		if (fog.cover <= 0.02) return;
		double room = fog.cover - Cover.noise(fogCoarse, fogFine, sources.seed() + 920, u / 130, v / 130);
		if (room <= 0) return;
		double fill = Math.min(1, 0.4 + 2.5 * room);
		int base = Math.max(ground[cell], (int) fog.baseY);
		map.add(cell, base, (int) fog.topY, SpanMap.tauOf(fog.density * fill), Kind.FOG);
	}
}
