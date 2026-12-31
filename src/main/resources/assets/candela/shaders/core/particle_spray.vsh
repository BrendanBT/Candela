#version 330
#extension GL_ARB_separate_shader_objects : require
#include <candela:particle_base.glsl>

layout(std140) uniform ElementData {
    vec4 Own[1];
};

void speck(int i, inout Speck s) {
}

#include <candela:particle_main.glsl>
