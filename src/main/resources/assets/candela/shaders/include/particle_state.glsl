// One particle, 48 bytes. Keep in sync with particle/Particles.java. STATE_BINDING is set by the shader that includes this.
struct Particle {
    vec4 place;  // xyz: blocks from the origin, w: age in seconds
    vec4 motion; // xyz: blocks per second, w: life in seconds; dead when age >= life
    uvec4 data;  // floor in world blocks (float bits), colour (rgba8), own random 0 to 1 (float bits), flags
    // flags: 1 = lying still, 2 = bounced, 4 = frost, bits 8-9 the kind
};

layout(std430, set = 0, binding = STATE_BINDING) buffer ParticleRing {
    Particle particles[];
};

layout(std140, set = 0, binding = PARAMS_BINDING) uniform ParticleFrame {
    vec4 SourceTime;  // x: seconds
    vec4 EyeFade;     // xyz: camera from the origin, w: alpha after a clear
    vec4 OriginShift; // xyz: how far the origin moved this frame
};

layout(push_constant) uniform Push {
    uint emitStart;
    uint emitCount;
    uint capacity;
    uint seed;
    float dt;
    uint flags; // 1: apply OriginShift, 2: write the image
};
