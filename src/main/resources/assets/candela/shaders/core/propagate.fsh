#version 330
#extension GL_ARB_separate_shader_objects : require

#include <candela:lighting.glsl>
#include <candela:shadow_lookup.glsl>
#include <candela:light_volume.glsl>

layout(location = 0) out vec4 fragColor;

const float KEEP = 0.985;
const float EMISSION = 1.15;
const float SUN_BOUNCE = 1.0;

const ivec3 SIDES[6] = ivec3[6](
    ivec3(1, 0, 0), ivec3(-1, 0, 0), ivec3(0, 1, 0), ivec3(0, -1, 0), ivec3(0, 0, 1), ivec3(0, 0, -1)
);

// One step of light spreading: each open block averages its neighbours, and solid neighbours reflect
// light in their own colour. Running this every frame gives any number of bounces over time.
void main() {
    ivec3 local = volume_position(ivec2(gl_FragCoord.xy));
    vec4 block = texelFetch(BlockSampler, ivec2(gl_FragCoord.xy), 0);
    if (block.a > 0.75) {
        fragColor = vec4(0.0);
        return;
    }
    if (block.a > 0.25) {
        fragColor = vec4(block.rgb * EMISSION, 1.0);
        return;
    }

    vec3 here = texelFetch(LightSampler, ivec2(gl_FragCoord.xy), 0).rgb;
    vec3 center = vec3(local) + 0.5 - VolumeCamera.xyz;
    vec3 sun = ShadowParams.x > 0.0 ? LightColorPhase.rgb * shadow_lit(center) * SUN_BOUNCE : vec3(0.0);
    vec3 total = vec3(0.0);
    for (int i = 0; i < 6; i++) {
        ivec3 next = local + SIDES[i];
        if (!volume_inside(next)) {
            // Assume more of the same outside, or a dark rim forms and moves along with the volume.
            total += here;
            continue;
        }
        ivec2 texel = volume_texel(next);
        vec4 neighbour = texelFetch(BlockSampler, texel, 0);
        if (neighbour.a > 0.75) {
            float facing = max(dot(vec3(-SIDES[i]), LightDirDensity.xyz), 0.0);
            total += bounce_tint(neighbour.rgb) * (here + sun * facing);
        } else {
            total += texelFetch(LightSampler, texel, 0).rgb;
        }
    }
    fragColor = vec4(min(total / 6.0 * KEEP, vec3(8.0)), 1.0);
}
