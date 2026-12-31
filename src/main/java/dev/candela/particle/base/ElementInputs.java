package dev.candela.particle.base;

import dev.candela.weather.falls.Fall;
import dev.candela.weather.falls.Falls;
import dev.candela.weather.feed.AtmosphereFeed;
import dev.candela.weather.rain.RainState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** What an element may ask about this frame. {@code quality} is the level of its own feature, 1 to 4; {@code light} points to the sun or moon. */
public record ElementInputs(ClientLevel level, Vec3 eye, long ticks, float seconds, int quality, boolean submerged, Vector3f light) {
	/** Blocks around a fall's box that still belong to the fall. */
	private static final int FALL_SIDE = 4, FALL_END = 2;

	/** Whether the top block of a loaded column is snow. */
	public boolean snowTop(int x, int z) {
		var chunk = level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
		if (chunk == null) return false;
		var top = chunk.getBlockState(new BlockPos(x, chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15), z));
		return top.is(Blocks.SNOW) || top.is(Blocks.SNOW_BLOCK) || top.is(Blocks.POWDER_SNOW);
	}

	/** Ground wetness of a column: 0 is dry, at 1 no dust can rise. Follows the rain until the simulation offers the value. */
	public float wet(double x, double z) {
		return (float) Math.clamp(4 * rain(BlockPos.containing(x, eye.y, z)), 0.0, 1.0);
	}

	private double rain(BlockPos p) {
		if (!Double.isNaN(RainState.testStrength)) return RainState.testStrength;
		var source = AtmosphereFeed.source();
		if (source != null) return source.rain(p.getX(), p.getZ(), level.getGameTime());
		return level.getBiome(p).value().hasPrecipitation() ? level.getRainLevel(1) : 0;
	}

	/** Air temperature from biome and height, as the falls' spray takes it. */
	public float celsius(BlockPos p) {
		return (float) (Math.min(40, (level.getBiome(p).value().getBaseTemperature() - 0.15) * 30) - Math.max(0, p.getY() - 80) * 0.0625);
	}

	/** Whether a place belongs to a waterfall, where only the fall mist draws. */
	public boolean atFall(double x, double y, double z) {
		for (Fall fall : Falls.falls()) {
			if (x >= fall.minX() - FALL_SIDE && x <= fall.maxX() + 1 + FALL_SIDE && z >= fall.minZ() - FALL_SIDE && z <= fall.maxZ() + 1 + FALL_SIDE
					&& y >= fall.foot() - FALL_END && y <= fall.top() + FALL_END) return true;
		}
		return false;
	}

	/**
	 * A sprite's x, y, width and height in texels of its atlas. {@code atlas} is the atlas's id or its texture,
	 * for example {@code TextureAtlas.LOCATION_PARTICLES}.
	 */
	public static int[] sprite(Identifier atlas, Identifier name) {
		TextureAtlas[] found = new TextureAtlas[1];
		Minecraft.getInstance().getAtlasManager().forEach((id, each) -> {
			if (atlas.equals(id) || atlas.equals(each.location())) found[0] = each;
		});
		if (found[0] == null) throw new IllegalArgumentException("No atlas " + atlas);
		TextureAtlasSprite sprite = found[0].getSprite(name);
		var texture = found[0].getTexture().texture();
		// Not getX and getY: those are the corner of the border round the sprite.
		return new int[] {Math.round(sprite.getU0() * texture.getWidth(0)), Math.round(sprite.getV0() * texture.getHeight(0)),
			sprite.contents().width(), sprite.contents().height()};
	}
}
