package dev.candela.debug;

import dev.candela.Feature;
import dev.candela.Settings;
import dev.candela.particle.Emitter;
import dev.candela.particle.Particles;
import dev.candela.render.WaterPass;
import dev.candela.render.WaveWind;
import dev.candela.weather.falls.Falls;
import dev.candela.weather.local.LocalWind;
import dev.candela.weather.rain.Rain;
import dev.candela.weather.wind.SwayNames;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.AbstractBannerBlock;
import net.minecraft.world.level.block.AbstractCandleBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BaseTorchBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** The wind each thing near the player gets: picks the things and works out the wind for each as its own code does. */
public final class WindMarks {
	/** For tests: one shown mark, its place and the wind there in blocks per second. */
	public record Mark(String kind, double x, double y, double z, double vx, double vy, double vz) {
	}

	/** A thing that may get an arrow: where the arrow starts and where its wind is read. */
	static final class Found {
		int kind;
		long key;
		double x, y, z, sampleX, sampleY, sampleZ;
		/** Distance to the middle of its cell, and to the eye at the last choice. */
		double off, rank;
		double vx, vy, vz;
		/** The ticks a particle was first and last seen here. */
		long since, seen;
	}

	private static final int LEAVES = 0, PLANT = 1, PARTICLE = 2, WATER = 3, SPRAY = 4, RAIN = 5, STILL = 6;
	private static final String[] NAMES = {"leaves", "plant", "particle", "water", "spray", "rain", "still"};
	private static final int[] MOST = {7, 7, 5, 4, 3, 2, 5};
	private static final int SHOWN = 24, REACH = 16, BELOW = 6, ABOVE = 12, ROWS = 4;
	private static final Direction[] FACES = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.DOWN};

	/** Whether marks are wanted, so particles should report themselves. */
	public static boolean watching;
	private static boolean dirty;
	/** Ticks particles have to stay at a place for a mark, the gap that starts that over, and how long the mark stays after. */
	private static final int PROVEN = 20, GAP = 10, LINGER = 200;
	/** How far from a particle mark its particles may be. */
	private static final double AROUND = 6;
	private static long ticks, born;
	private static final Found[] particles = new Found[64];
	/** The blocks of the pass being made, one for each kind and 4 block cell. */
	private static Map<Long, Found> building = new HashMap<>();
	/** What the last pass found. */
	private static final List<Found> found = new ArrayList<>();
	static final List<Found> shown = new ArrayList<>();
	private static final Set<Long> shownKeys = new HashSet<>();
	private static final Map<Block, Integer> swayTypes = new IdentityHashMap<>();
	private static int row;
	private static BlockPos centre = BlockPos.ZERO;
	private static final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos(), beside = new BlockPos.MutableBlockPos();
	private static final double[] wind = new double[6];

	private WindMarks() {
	}

	static void tick(Minecraft client, boolean on) {
		watching = on && Settings.enabled && client.level != null && client.player != null && LocalWind.active();
		if (!watching) {
			if (dirty) clear();
			return;
		}
		long start = System.nanoTime();
		dirty = true;
		ticks++;
		scan(client.level);
		choose(client.player.position(), client.player.getEyePosition());
		WindOverlay.spent(System.nanoTime() - start);
	}

	private static void clear() {
		dirty = false;
		java.util.Arrays.fill(particles, null);
		building.clear();
		found.clear();
		shown.clear();
		shownKeys.clear();
		row = 0;
		WindStreaks.clear();
	}

	private static long key(int kind, double x, double y, double z) {
		return (long) kind << 60 | ((long) Math.floor(x / 4) & 0xFFFFF) << 40 | ((long) Math.floor(y / 4) & 0xFFFFF) << 20
			| (long) Math.floor(z / 4) & 0xFFFFF;
	}

	/** One of the game's light particles is here; a mark takes all those around it and follows them slowly. */
	public static void particle(double x, double y, double z) {
		Found near = null;
		double best = 0;
		int free = 0;
		for (int i = 0; i < particles.length; i++) {
			Found slot = particles[i];
			if (particles[free] != null && (slot == null || slot.seen < particles[free].seen)) free = i;
			if (slot == null) continue;
			double dx = x - slot.x, dy = y - slot.y, dz = z - slot.z;
			double apart = dx * dx + dy * dy + dz * dz;
			if (apart > AROUND * AROUND) continue;
			// A shown mark goes before any other, however near.
			if (shownKeys.contains(slot.key)) apart -= AROUND * AROUND;
			if (near == null || apart < best) {
				near = slot;
				best = apart;
			}
		}
		if (near == null) {
			Found made = make(PARTICLE, x, y, z);
			made.key = (long) PARTICLE << 60 | ++born;
			made.since = made.seen = ticks;
			particles[free] = made;
			return;
		}
		if (!proven(near) && ticks - near.seen > GAP) near.since = ticks;
		if (near.seen != ticks) {
			near.x = near.sampleX += 0.01 * (x - near.x);
			near.y = near.sampleY += 0.01 * (y - near.y);
			near.z = near.sampleZ += 0.01 * (z - near.z);
			near.seen = ticks;
		}
	}

	private static boolean proven(Found slot) {
		return slot.seen - slot.since >= PROVEN;
	}

	private static Found make(int kind, double x, double y, double z) {
		Found made = new Found();
		made.kind = kind;
		made.key = key(kind, x, y, z);
		made.x = made.sampleX = x;
		made.y = made.sampleY = y;
		made.z = made.sampleZ = z;
		return made;
	}

	/** A few rows of the box around the player each tick. */
	private static void scan(ClientLevel level) {
		if (row == 0) centre = Minecraft.getInstance().player.blockPosition();
		for (int end = Math.min(row + ROWS, 2 * REACH + 1); row < end; row++) {
			for (int dy = -BELOW; dy <= ABOVE; dy++) {
				for (int dz = -REACH; dz <= REACH; dz++) {
					at.set(centre.getX() + row - REACH, centre.getY() + dy, centre.getZ() + dz);
					look(level, level.getBlockState(at));
				}
			}
		}
		if (row < 2 * REACH + 1) return;
		row = 0;
		found.clear();
		found.addAll(building.values());
		building.clear();
		others(level);
	}

	private static void look(ClientLevel level, BlockState state) {
		if (state.isAir()) return;
		Block block = state.getBlock();
		int type = swayTypes.computeIfAbsent(block, b -> SwayNames.typeOfBlock(BuiltInRegistries.BLOCK.getKey(b)));
		int x = at.getX(), y = at.getY(), z = at.getZ();
		if (type == SwayNames.LEAVES) {
			for (Direction face : FACES) {
				if (!level.getBlockState(beside.setWithOffset(at, face)).isAir()) continue;
				keep(LEAVES, x + 0.5 + 0.65 * face.getStepX(), y + 0.5 + 0.65 * face.getStepY(), z + 0.5 + 0.65 * face.getStepZ(), true);
				return;
			}
		} else if (block instanceof BaseTorchBlock || block instanceof AbstractCandleBlock || block instanceof BaseFireBlock
			|| block instanceof AbstractBannerBlock) {
			keep(STILL, x + 0.5, y + 1.2, z + 0.5, false);
		} else if (type != 0) {
			VoxelShape shape = state.getShape(level, at);
			keep(PLANT, x + 0.5, y + (shape.isEmpty() ? 1 : shape.max(Direction.Axis.Y)) + 0.2, z + 0.5, true);
		} else {
			FluidState fluid = state.getFluidState();
			if (fluid.is(FluidTags.WATER) && level.getBlockState(beside.setWithOffset(at, Direction.UP)).isAir()) {
				keep(WATER, x + 0.5, y + fluid.getHeight(level, at) + 0.15, z + 0.5, false);
			}
		}
	}

	/** Keeps the block at {@code at} if it is the nearest of its kind to the middle of its cell. */
	private static void keep(int kind, double x, double y, double z, boolean atBlock) {
		double bx = at.getX() + 0.5, by = at.getY() + 0.5, bz = at.getZ() + 0.5;
		double dx = (at.getX() & 3) - 1.5, dy = (at.getY() & 3) - 1.5, dz = (at.getZ() & 3) - 1.5;
		double off = dx * dx + dy * dy + dz * dz;
		long key = key(kind, at.getX(), at.getY(), at.getZ());
		Found old = building.get(key);
		if (old != null && old.off <= off) return;
		Found made = make(kind, x, y, z);
		made.key = key;
		made.off = off;
		if (atBlock) {
			made.sampleX = bx;
			made.sampleY = by;
			made.sampleZ = bz;
		}
		building.put(key, made);
	}

	/** What is not a block: dropped items, spray and rain. */
	private static void others(ClientLevel level) {
		for (Entity entity : level.entitiesForRendering()) {
			if (!(entity instanceof ItemEntity)) continue;
			Found made = make(STILL, entity.getX(), entity.getY() + 0.5, entity.getZ());
			// Set apart from the keys of cells by the top bit.
			made.key = Long.MIN_VALUE | entity.getId();
			found.add(made);
		}
		if (Particles.active()) {
			for (Emitter emitter : Falls.emitters()) found.add(make(SPRAY, emitter.x(), emitter.y() + 1, emitter.z()));
		}
		for (int i = (centre.getX() - REACH - 4) >> 3; i <= (centre.getX() + REACH) >> 3; i++) {
			for (int j = (centre.getZ() - REACH - 4) >> 3; j <= (centre.getZ() + REACH) >> 3; j++) {
				int x = 8 * i + 4, z = 8 * j + 4;
				float top = LocalWind.columnTop(x, z);
				if (Float.isNaN(top) || !level.isRainingAt(at.set(x, (int) Math.floor(top + 2.5), z))) continue;
				Found made = make(RAIN, x, top + 2.5, z);
				made.key = key(RAIN, x, 0, z);
				found.add(made);
			}
		}
	}

	private static void choose(Vec3 feet, Vec3 eye) {
		List<Found> near = new ArrayList<>();
		for (Found one : found) offer(near, one, feet, eye);
		for (int i = 0; i < particles.length; i++) {
			Found slot = particles[i];
			if (slot == null) continue;
			if (ticks - slot.seen > (proven(slot) ? LINGER : GAP)) particles[i] = null;
			else if (proven(slot)) offer(near, slot, feet, eye);
		}
		near.sort(Comparator.comparingDouble(one -> one.rank));
		int[] count = new int[NAMES.length];
		List<Found> chosen = new ArrayList<>(SHOWN);
		for (Found one : near) {
			if (chosen.size() == SHOWN) break;
			if (count[one.kind]++ < MOST[one.kind]) chosen.add(one);
		}
		for (Found one : chosen) {
			// A new pass makes new objects for the same things: keep the wind until the next frame works it out.
			for (Found old : shown) {
				if (old.key == one.key && old != one) {
					one.vx = old.vx;
					one.vy = old.vy;
					one.vz = old.vz;
				}
			}
		}
		shown.clear();
		shown.addAll(chosen);
		shownKeys.clear();
		for (Found one : shown) shownKeys.add(one.key);
	}

	private static void offer(List<Found> to, Found one, Vec3 feet, Vec3 eye) {
		double dy = one.y - feet.y;
		if (dy < -BELOW || dy > ABOVE || feet.distanceToSqr(one.x, one.y, one.z) > REACH * REACH) return;
		// A shown mark counts as nearer; one of particles is not pushed out by a new one at all.
		double kept = !shownKeys.contains(one.key) ? 0 : one.kind == PARTICLE ? 100 : 1.5;
		one.rank = Math.sqrt(eye.distanceToSqr(one.x, one.y, one.z)) - kept;
		to.add(one);
	}

	/** Works out the wind of every shown mark, once a frame. */
	static void update(ClientLevel level) {
		if (!LocalWind.hold()) return;
		for (Found one : shown) {
			LocalWind.at(one.sampleX, one.sampleY, one.sampleZ, wind);
			one.vx = one.vy = one.vz = 0;
			switch (one.kind) {
				case PARTICLE -> set(one, 0.4 * wind[0], 0.4 * wind[1], 0.4 * wind[2]);
				case SPRAY -> set(one, wind[0], wind[1], wind[2]);
				case LEAVES, PLANT -> sway(level, one);
				case WATER -> water(one);
				case RAIN -> {
					if (Feature.RAIN.on() && Rain.drops > 0) set(one, Rain.windX, 0, Rain.windZ);
				}
				default -> {
				}
			}
		}
	}

	private static void set(Found one, double x, double y, double z) {
		one.vx = x;
		one.vy = y;
		one.vz = z;
	}

	/** The air at the plant, not how far it bends: that is sway_bend in include/sway.glsl. */
	private static void sway(ClientLevel level, Found one) {
		if (!Settings.windSway) return;
		at.set(one.sampleX, one.sampleY, one.sampleZ);
		int sky = Math.max(level.getBrightness(LightLayer.SKY, at), level.getBrightness(LightLayer.SKY, beside.setWithOffset(at, Direction.UP)));
		double open = Math.clamp((sky - 1) / 3.0, 0, 1);
		set(one, wind[0] * open, 0, wind[2] * open);
	}

	/** wave_wind in include/waves.glsl: change both. */
	private static void water(Found one) {
		if (!WaterPass.wanted() || WaveWind.sea() < 0.01) return;
		double x = wind[0], z = wind[2], gx = LocalWind.globalX(), gz = LocalWind.globalZ();
		double speed = Math.hypot(x, z);
		double angle = WaveWind.angle();
		if (speed > 0.05) angle += Math.atan2(gx * z - gz * x, gx * x + gz * z);
		double open = LocalWind.openWater((int) Math.floor(one.sampleX), (int) Math.floor(one.sampleZ));
		double size = Math.min(speed, 1.6 * Math.max(Math.hypot(gx, gz), 0.5)) * (0.15 + 0.85 * open);
		set(one, Math.cos(angle) * size, 0, Math.sin(angle) * size);
	}

	public static List<Mark> snapshot() {
		return shown.stream().map(one -> new Mark(NAMES[one.kind], one.x, one.y, one.z, one.vx, one.vy, one.vz)).toList();
	}
}
