package dev.candela.weather.cloud;

import dev.candela.weather.LocalWeather;
import dev.candela.weather.WindLayer;
import dev.candela.weather.SkyWind;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.model.Kind;
import dev.candela.weather.span.SimulatedSource;
import dev.candela.weather.span.SpanMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** What the simulated sky on screen means to others: fog at the eye, shade on the ground, and what is overhead. */
public final class SpanSky {
	/** What stands over a place: rain rate, thickness of cloud and how much of a storm cell it is, all 0..1. */
	public record Overhead(float rate, float thickness, float storm) {
	}

	private static java.util.function.Supplier<List<CloudShadeMap.Cloud>> shadeClouds = List::of;
	private static List<CloudShadeMap.Cloud> drawn = List.of();
	private static double shadeX, shadeZ, shadeReach;
	private static boolean shadePending;
	private static float base = Float.NaN;

	private static @Nullable SpanMap latest;
	private static int keyframes;
	private static long newest;

	private SpanSky() {
	}

	/** The cloud map last handed to the picture, or null. */
	public static @Nullable SpanMap latest() {
		return latest;
	}

	/** Cloud maps taken since the game started. */
	public static int keyframes() {
		return keyframes;
	}

	/** Cloud or fog at the eye, 0..1; none under a roof. */
	static float inside(Vec3 eye, double time) {
		SimulatedSource.Keys keys = AtmosphereFeed.keys();
		var level = Minecraft.getInstance().level;
		if (keys == null || level == null) return 0;
		float open = Math.min(1, level.getBrightness(LightLayer.SKY, net.minecraft.core.BlockPos.containing(eye)) / 12.0F);
		float weight = SpanClouds.weight(keys, time);
		float a = keys.from().densityAt(eye.x, eye.y, eye.z), b = keys.to().densityAt(eye.x, eye.y, eye.z);
		return Math.min(1, (a + (b - a) * weight) * 1.4F) * open;
	}

	/** The overhead state, or null while the built in weather is all there is. */
	public static @Nullable Overhead overhead(double x, double z) {
		SimulatedSource.Keys keys = AtmosphereFeed.keys();
		if (!SpanClouds.active() || keys == null) return null;
		SpanMap map = keys.to();
		int cell = map.cell(x, z);
		if (cell < 0) return null;
		float thickness = 0, storm = 0;
		for (int span = 0; span < map.count(cell); span++) {
			if (map.kind(cell, span) == Kind.FOG) continue;
			thickness += (map.top(cell, span) - map.base(cell, span)) * map.density(cell, span) / 80.0F;
			if (map.kind(cell, span) == Kind.CUMULONIMBUS) storm = map.density(cell, span);
		}
		return new Overhead(map.rain(cell), Math.min(1, thickness), storm);
	}

	static boolean rainCloud(double x, double z) {
		SimulatedSource.Keys keys = AtmosphereFeed.keys();
		if (keys == null) return false;
		int cell = keys.to().cell(x, z);
		return cell >= 0 && keys.to().rain(cell) > 0;
	}

	/** World height rain starts from: the mean base of the raining cells on screen, NaN with none. */
	static double lowBase() {
		return base;
	}

	/** Remembers the clouds of a new sky for the shade map, in the frame carried by the low wind. */
	static void shade(SimulatedSource.Keys keys, int radius, SpanBlocks @Nullable [] blocks) {
		SkyWind wind = LocalWeather.wind();
		if (wind == null) return;
		SpanMap map = keys.to();
		if (map.time() > newest || map.time() < newest - 1200) {
			newest = map.time();
			keyframes++;
		}
		latest = map;
		double carryX = wind.offsetX(WindLayer.LOW, map.time()), carryZ = wind.offsetZ(WindLayer.LOW, map.time());
		List<CloudShadeMap.Cloud> clouds = new ArrayList<>();
		double bases = 0;
		int rainy = 0;
		int middle = map.side() / 2;
		// Every second cell each way: the shade map is coarser than that.
		for (int row = middle - radius; row < middle + radius; row += 2) {
			for (int column = middle - radius; column < middle + radius; column += 2) {
				int cell = row * map.side() + column;
				double x = (map.originX() + column) * (double) SpanMap.CELL - carryX;
				double z = (map.originZ() + row) * (double) SpanMap.CELL - carryZ;
				for (int span = 0; span < map.count(cell); span++) {
					int kind = map.kind(cell, span);
					if (kind == Kind.FOG) continue;
					float density = map.density(cell, span);
					float weight = SpanGroup.of(kind) == SpanGroup.LOW ? 1 : SpanGroup.of(kind) == SpanGroup.MID ? 0.6F : 0.25F;
					clouds.add(new CloudShadeMap.Cloud(x, z, SpanMap.CELL * 2, map.base(cell, span), map.top(cell, span), density,
						SpanColumns.opacity(kind, density) * weight));
					if (map.rain(cell) > 0 && SpanGroup.of(kind) == SpanGroup.LOW) {
						bases += map.base(cell, span);
						rainy++;
					}
				}
			}
		}
		base = rainy == 0 ? Float.NaN : (float) (bases / rainy);
		shadeClouds = () -> clouds;
		shadeX = (map.originX() + middle) * (double) SpanMap.CELL - carryX;
		shadeZ = (map.originZ() + middle) * (double) SpanMap.CELL - carryZ;
		if (blocks != null) {
			// The sky that is drawn: each column of its blocks, so a patch lies where the sun's ray through the cloud lands.
			Column[] columns = new Column[blocks.length];
			for (int i = 0; i < blocks.length; i++) {
				SpanGroup group = SpanGroup.values()[i];
				// Each group drifts with its own wind; the map lies in the low one's frame.
				columns[i] = new Column(blocks[i].after, blocks[i].style, blocks[i].side,
					blocks[i].originX * 12.0 + group.drift(wind, map.time(), true) - carryX,
					blocks[i].originZ * 12.0 + group.drift(wind, map.time(), false) - carryZ,
					group == SpanGroup.LOW ? 1 : group == SpanGroup.MID ? 0.6F : 0.25F);
			}
			Column low = columns[columns.length - 1];
			shadeX = low.x + low.side * 6.0;
			shadeZ = low.z + low.side * 6.0;
			shadeClouds = () -> drawn = drawn(columns);
		}
		shadeReach = (radius - 2) * (double) SpanMap.CELL;
		shadePending = true;
	}

	/** One group's blocks as they are now; {@code SpanBlocks} replaces its arrays and never writes them again. */
	private record Column(long[] blocks, byte[] style, int side, double x, double z, float weight) {
	}

	private static List<CloudShadeMap.Cloud> drawn(Column[] groups) {
		List<CloudShadeMap.Cloud> out = new ArrayList<>();
		for (Column group : groups) {
			for (int cell = 0; cell < group.side * group.side; cell++) {
				int count = 0, lowest = -1, highest = 0;
				for (int word = 0; word < SpanBlocks.WORDS; word++) {
					long bits = group.blocks[cell * SpanBlocks.WORDS + word];
					if (bits == 0) continue;
					count += Long.bitCount(bits);
					if (lowest < 0) lowest = word * 64 + Long.numberOfTrailingZeros(bits);
					highest = word * 64 + 64 - Long.numberOfLeadingZeros(bits);
				}
				if (count == 0) continue;
				float base = SpanBlocks.BOTTOM_Y + lowest * 4;
				// Thickness is what is filled, so gaps in the column count for nothing.
				out.add(new CloudShadeMap.Cloud(group.x + cell % group.side * 12, group.z + cell / group.side * 12, 12, base,
					Math.min(base + count * 4, SpanBlocks.BOTTOM_Y + highest * 4), (group.style[cell * 3 + 2] & 15) / 15.0F, group.weight));
			}
		}
		return out;
	}

	/** For tests: the drawn cloud columns of the last map, in the low wind's frame. */
	public static List<CloudShadeMap.Cloud> drawnClouds() {
		return drawn;
	}

	/** Hands the clouds to the shade map once it is free. */
	static void updateShade(SkyWind wind) {
		if ((shadePending || CloudShade.turned()) && CloudShade.take(wind, shadeX, shadeZ, shadeReach, shadeClouds)) shadePending = false;
	}

	static void release() {
		latest = null;
		shadeClouds = List::of;
		drawn = List.of();
		shadePending = false;
		base = Float.NaN;
	}
}
