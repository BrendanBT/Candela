#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform Shadow {
    mat4 ShadowClip;
};

layout(location = 0) in vec3 Position;

void main() {
    gl_Position = ShadowClip * vec4(Position, 1.0);
}
