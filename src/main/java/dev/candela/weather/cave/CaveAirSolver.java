package dev.candela.weather.cave;

import dev.candela.weather.AirWater;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Moves the air of every roofed node toward its mix of outside and inside. Keeps what it had, so changes come in over
 * {@link #STATE} and {@link #DRAFT} seconds. One thread at a time. No Minecraft.
 */
final class CaveAirSolver {
	private static final double STATE = 4, DRAFT = 10;
	private static final int N = CaveState.VALUES;

	/** Where a node's values are heading: from, to and seconds gone, per value. */
	private record Held(float[] from, float[] to, float[] now, float[] gone) {
	}

	private Map<Long, Held> held = new HashMap<>();
	private final OutsideLag lag = new OutsideLag();
	private final double[] far = new double[2];
	private boolean started;

	CaveState step(CaveModel m, Outside out, double seconds) {
		lag.step(out.temperature(), out.moisture() * AirWater.SHARED.capacity(out.temperature()), seconds);
		List<CaveRegion> spaces = m.result.all;
		CaveDraft.Flows[] flows = new CaveDraft.Flows[spaces.size()];
		for (int r = 0; r < flows.length; r++) {
			flows[r] = CaveDraft.of(spaces.get(r).openings(), spaces.get(r).volume(), m.celsius[r], out);
		}
		int count = m.node.length;
		float[] values = new float[count * N], speed = new float[count];
		float[][] target = new float[count][N];
		for (int i = 0; i < count; i++) {
			int r = m.result.region[m.node[i]];
			mix(m, i, spaces.get(r), flows[r], target[i]);
			speed[i] = (float) Math.sqrt(target[i][2] * target[i][2] + target[i][3] * target[i][3] + target[i][4] * target[i][4]);
		}
		Map<Long, Held> next = new HashMap<>(count * 2);
		for (int i = 0; i < count; i++) {
			long key = m.key(i);
			Held h = held.get(key);
			// A wall that opens or shuts can move a cell's air to another part.
			for (long other = key & ~3L; h == null && other <= (key | 2); other++) h = held.get(other);
			exchange(m, i, target, speed[i]);
			if (h == null) {
				h = new Held(target[i].clone(), target[i].clone(), target[i].clone(), new float[N]);
				if (started) {
					for (int k = CaveState.WIND_X; k < N; k++) h.from[k] = h.now[k] = 0;
				}
			} else {
				h = new Held(h.from.clone(), h.to.clone(), h.now.clone(), h.gone.clone());
				advance(h, target[i], seconds);
			}
			next.put(key, h);
			System.arraycopy(h.now, 0, values, i * N, N);
		}
		held = next;
		started = true;
		return new CaveState(m, values, regions(m, values, flows), out);
	}

	/** Takes some of the air from upwind, the more the faster it flows, so neighbours trade slowly. */
	private void exchange(CaveModel m, int i, float[][] target, float speed) {
		int up = m.back[i];
		if (up < 0) return;
		float share = Math.min(0.3F, 0.02F + 0.3F * speed);
		Held h = held.get(m.key(up));
		if (h == null) return;
		for (int k = CaveState.TEMPERATURE; k <= CaveState.VAPOUR; k++) target[i][k] += (h.now[k] - target[i][k]) * share;
	}

	private static void advance(Held h, float[] target, double seconds) {
		for (int k = 0; k < N; k++) {
			double duration = k < CaveState.WIND_X ? STATE : DRAFT;
			// A real change starts a new ramp; a slow drift just moves the end of this one.
			if (Math.abs(target[k] - h.to[k]) > (k == CaveState.TEMPERATURE ? 0.5F : k == CaveState.VAPOUR ? 0.25F : 0.02F)) {
				h.from[k] = h.now[k];
				h.gone[k] = 0;
			}
			h.to[k] = target[k];
			h.gone[k] = (float) Math.min(duration, h.gone[k] + seconds);
			h.now[k] = h.gone[k] >= duration ? h.to[k] : (float) (h.from[k] + (h.to[k] - h.from[k]) * h.gone[k] / duration);
		}
	}

	private void mix(CaveModel m, int i, CaveRegion space, CaveDraft.Flows flows, float[] to) {
		int n = m.node[i], via = m.result.via[n];
		BiomeAir biome = m.biomes[m.biome[i]];
		double share = 0, distance = 0, reach = 0;
		CaveOpening o = null;
		if (via >= 0) {
			o = space.openings().get(via);
			double straight = Math.sqrt(sq(m.x[i] - o.x()) + sq(m.y[i] - o.y()) + sq(m.z[i] - o.z()));
			distance = Math.max(straight, m.distance[i] - 4);
			reach = Math.clamp(4 * Math.sqrt(o.area()), 5, 32);
			share = o.area() / (o.area() + 4.0) * Math.exp(-distance / reach);
		} else if (space.wayOutUnknown()) {
			share = 0.15;
			distance = 64;
		}
		// Shallow ordinary spaces are houses and mines, which keep drier than the land.
		double shelter = biome.special() ? 0 : Math.clamp(1 - (m.depth[i] - 6) / 10, 0, 1);
		double base = biome.humidity() + (Math.min(biome.humidity(), 0.4) - biome.humidity()) * shelter;
		double drip = biome.drips() ? 1 : m.wet[i] > 0 ? 0.5 : 0.1;
		double humidity = Math.clamp(base + 0.25 * m.wet[i] + 0.1 * drip * (1 - shelter) + 0.1 * m.plants[i]
			- 0.2 * m.heat[i] - 0.2 * m.lava[i], 0.2, 1);
		lag.at(distance, far);
		double mean = biome.celsius() + 8 * m.heat[i] + 14 * m.lava[i] - 8 * m.ice[i];
		double surface = Math.max(share, Math.exp(-m.depth[i] / 12));
		double inside = mean + (far[0] - mean) * surface;
		double temperature = inside + (far[0] - inside) * share;
		double vapour = humidity * AirWater.SHARED.capacity(inside);
		vapour += (far[1] - vapour) * share;
		to[CaveState.TEMPERATURE] = (float) temperature;
		to[CaveState.VAPOUR] = (float) vapour;
		if (o != null) wind(m, i, o, flows, via, distance, reach, to);
	}

	private void wind(CaveModel m, int i, CaveOpening o, CaveDraft.Flows flows, int via, double distance, double reach, float[] to) {
		int r = m.result.region[m.node[i]];
		// The doorway's own speed at the opening, spreading over the passage further in.
		double wide = Math.max(o.area(), m.passage[r][Math.min((int) m.distance[i] / 4, 127)]);
		double area = o.area() + (wide - o.area()) * Math.clamp((distance - 2) / reach, 0, 1);
		double in = flows.net()[via] / area;
		if (flows.exchange() > 0) {
			// Warm air leaves along the top and cold comes in along the floor, or the reverse.
			boolean top = m.y[i] > o.y();
			boolean warm = m.celsius[r] > lagged();
			in += (top == warm ? -1 : 1) * flows.exchange() * o.area() / area * Math.exp(-distance / (2 * reach));
		}
		in = Math.clamp(in, -4, 4);
		int back = m.result.back[m.node[i]];
		double dx = o.inX(), dy = o.inY(), dz = o.inZ();
		if (back >= 0 && back < 6) {
			dx = back == 0 ? 1 : back == 1 ? -1 : 0;
			dy = back == 2 ? 1 : back == 3 ? -1 : 0;
			dz = back == 4 ? 1 : back == 5 ? -1 : 0;
		}
		to[CaveState.WIND_X] = (float) (in * dx);
		to[CaveState.WIND_Y] = (float) (in * dy);
		to[CaveState.WIND_Z] = (float) (in * dz);
	}

	private double lagged() {
		lag.at(0, far);
		return far[0];
	}

	private static double sq(double v) {
		return v * v;
	}

	private static List<CaveState.Region> regions(CaveModel m, float[] values, CaveDraft.Flows[] flows) {
		int spaces = flows.length;
		double[] temperature = new double[spaces], moisture = new double[spaces], draft = new double[spaces], count = new double[spaces];
		for (int i = 0; i < m.node.length; i++) {
			int r = m.result.region[m.node[i]], at = i * N;
			double t = values[at + CaveState.TEMPERATURE];
			temperature[r] += t;
			moisture[r] += Math.min(1, values[at + CaveState.VAPOUR] / AirWater.SHARED.capacity(t));
			draft[r] = Math.max(draft[r], Math.sqrt(sq(values[at + 2]) + sq(values[at + 3]) + sq(values[at + 4])));
			count[r]++;
		}
		List<CaveState.Region> out = new ArrayList<>(spaces);
		for (int r = 0; r < spaces; r++) {
			CaveRegion space = m.result.all.get(r);
			double n = Math.max(count[r], 1);
			out.add(new CaveState.Region((float) (temperature[r] / n), (float) (moisture[r] / n), (float) draft[r], space.volume(),
				space.openness(), flows[r].net(), flows[r].exchange()));
		}
		return List.copyOf(out);
	}
}
