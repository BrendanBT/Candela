package dev.candela.render;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.renderer.blockentity.state.BeaconRenderState;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.blockentity.state.EndGatewayRenderState;
import net.minecraft.world.phys.Vec3;

/**
 * Where beacon and end gateway beams stand. They are not in the light volume, so bloom tests whether a surface lies
 * inside one: the solid core of a beam writes depth, and nothing else is in that thin column.
 */
final class BloomBeams {
	static final int MAX = 8;
	static final int BYTES = MAX * 32;
	// Core radius the game draws, and a little for depth precision.
	private static final float BEACON = 0.2F, GATEWAY = 0.15F, SLACK = 0.03F;

	private record Beam(float x, float z, float bottom, float top, float radius) {
	}

	/** Writes two vec4 per beam, nearest first, and returns how many there are. */
	static int write(ByteBuffer out, List<BlockEntityRenderState> states, Vec3 eye) {
		List<Beam> beams = new ArrayList<>();
		for (BlockEntityRenderState state : states) {
			float x = (float) (state.blockPos.getX() + 0.5 - eye.x), z = (float) (state.blockPos.getZ() + 0.5 - eye.z);
			float y = (float) (state.blockPos.getY() - eye.y);
			if (state instanceof BeaconRenderState beacon && !beacon.sections.isEmpty()) {
				beams.add(new Beam(x, z, y + 1.0F, y + 4096.0F, BEACON * beacon.beamRadiusScale + SLACK));
			} else if (state instanceof EndGatewayRenderState gateway && gateway.scale > 0.0F) {
				beams.add(new Beam(x, z, y - gateway.height, y + gateway.height + 1.0F, GATEWAY + SLACK));
			}
		}
		beams.sort(Comparator.comparingDouble(beam -> beam.x * beam.x + beam.z * beam.z));
		int count = Math.min(MAX, beams.size());
		for (int i = 0; i < count; i++) {
			Beam beam = beams.get(i);
			out.putFloat(beam.x).putFloat(beam.z).putFloat(beam.bottom).putFloat(beam.top)
				.putFloat(beam.radius).putFloat(0.0F).putFloat(0.0F).putFloat(0.0F);
		}
		return count;
	}
}
