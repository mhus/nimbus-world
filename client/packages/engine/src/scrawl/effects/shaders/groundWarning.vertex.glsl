// Ground Warning Vertex Shader
precision highp float;

// Attributes
attribute vec3 position;
attribute vec2 uv;

// Uniforms
uniform mat4 worldViewProjection;

// Varyings
varying vec2 vOffset; // Place in the circle: 0 = center, length 1 = edge

void main(void) {
    vOffset = uv;
    gl_Position = worldViewProjection * vec4(position, 1.0);
}
