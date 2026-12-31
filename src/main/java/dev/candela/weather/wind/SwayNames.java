package dev.candela.weather.wind;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Which block sprites may move, and how much at their bottom and top edge. Sprites that solid blocks also use stay out.
 * Potted flowers share the flower's sprite, so they are included.
 */
public final class SwayNames {
	public static final int LEAVES = 1;
	public static final int PLANT = 2;
	public static final int CROP = 3;
	public static final int HANGING = 4;
	public static final int VINE = 5;
	public static final int WATER = 6;

	public record Entry(int type, float bottom, float top) {
	}

	private static final Entry LEAF = new Entry(LEAVES, 1.0F, 1.0F);
	private static final Map<String, Entry> NAMES = new HashMap<>();

	static {
		// Single blocks: the root is still.
		add(new Entry(PLANT, 0.0F, 1.0F), "short_grass", "fern", "bush", "firefly_bush", "firefly_bush_emissive",
			"dead_bush", "short_dry_grass", "tall_dry_grass", "dandelion", "poppy", "blue_orchid", "allium", "azure_bluet",
			"red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy", "cornflower", "lily_of_the_valley",
			"wither_rose", "torchflower", "open_eyeblossom", "open_eyeblossom_emissive", "closed_eyeblossom", "cactus_flower",
			"crimson_roots", "warped_roots", "nether_sprouts", "crimson_fungus", "warped_fungus", "oak_sapling",
			"spruce_sapling", "birch_sapling", "jungle_sapling", "acacia_sapling", "dark_oak_sapling", "cherry_sapling",
			"pale_oak_sapling", "yellow_poplar_sapling", "mangrove_propagule");
		// Two blocks tall: the halves meet at one weight.
		for (String plant : new String[] {"tall_grass", "large_fern", "sunflower", "lilac", "rose_bush", "peony"}) {
			add(new Entry(PLANT, 0.0F, 0.5F), plant + "_bottom");
			add(new Entry(PLANT, 0.5F, 1.0F), plant + "_top");
		}
		add(new Entry(PLANT, 0.5F, 1.0F), "sunflower_front", "sunflower_back");
		// Stacked to any height: one weight, so there are no seams.
		add(new Entry(PLANT, 0.5F, 0.5F), "sugar_cane", "twisting_vines", "twisting_vines_plant");
		add(new Entry(VINE, 0.5F, 0.5F), "vine");
		add(new Entry(HANGING, 0.5F, 0.5F), "weeping_vines", "weeping_vines_plant", "cave_vines", "cave_vines_plant",
			"cave_vines_lit", "cave_vines_plant_lit", "pale_hanging_moss", "pale_hanging_moss_tip");
		add(new Entry(HANGING, 1.0F, 0.0F), "hanging_roots", "mangrove_propagule_hanging");
		add(new Entry(WATER, 0.5F, 0.5F), "kelp", "kelp_plant");
		add(new Entry(WATER, 0.0F, 1.0F), "seagrass");
		add(new Entry(WATER, 0.0F, 0.5F), "tall_seagrass_bottom");
		add(new Entry(WATER, 0.5F, 1.0F), "tall_seagrass_top");
		Entry crop = new Entry(CROP, 0.0F, 1.0F);
		stages(crop, "wheat_stage", 8);
		stages(crop, "carrots_stage", 4);
		stages(crop, "potatoes_stage", 4);
		stages(crop, "beetroots_stage", 4);
		stages(crop, "nether_wart_stage", 3);
		stages(crop, "sweet_berry_bush_stage", 4);
		stages(crop, "torchflower_crop_stage", 2);
		add(crop, "melon_stem", "pumpkin_stem", "attached_melon_stem", "attached_pumpkin_stem");
	}

	private SwayNames() {
	}

	private static void add(Entry entry, String... names) {
		for (String name : names) NAMES.put("block/" + name, entry);
	}

	private static void stages(Entry entry, String prefix, int count) {
		for (int i = 0; i < count; i++) add(entry, prefix + i);
	}

	/** Null for a sprite that stays still. Any mod's {@code *_leaves} counts as leaves. */
	public static @Nullable Entry of(Identifier sprite) {
		String path = sprite.getPath();
		if (path.startsWith("block/") && path.endsWith("_leaves")) return LEAF;
		return sprite.getNamespace().equals("minecraft") ? NAMES.get(path) : null;
	}

	/** The type of a block that sways in the air, guessed from the sprites named like it; 0 for still and water plants. */
	public static int typeOfBlock(Identifier id) {
		if (id.getPath().endsWith("_leaves")) return LEAVES;
		if (!id.getNamespace().equals("minecraft")) return 0;
		String path = "block/" + id.getPath();
		Entry entry = NAMES.get(path);
		if (entry == null) entry = NAMES.get(path + "_bottom");
		if (entry == null) entry = NAMES.get(path + "_stage0");
		return entry == null || entry.type == WATER ? 0 : entry.type;
	}
}
