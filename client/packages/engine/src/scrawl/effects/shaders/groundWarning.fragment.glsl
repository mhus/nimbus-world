// Ground Warning Fragment Shader
precision highp float;

// Varyings
varying vec2 vOffset;

// Uniforms
uniform vec3 color;
uniform float alpha;
uniform float progress; // 0-1: how far the circle is filled, 1 = strike
uniform float edge;     // Width of the edge relative to the radius

void main(void) {
    float dist = length(vOffset);
    if (dist > 1.0) {
        discard;
    }

    float outline = smoothstep(1.0 - edge, 1.0 - edge * 0.7, dist);
    float filled = 1.0 - step(progress, dist);
    // The front of the filling is bright, it runs to the edge
    float front = filled * smoothstep(progress - edge, progress, dist);

    float strength = max(max(0.15, filled * 0.45), max(outline, front * 0.8));
    gl_FragColor = vec4(mix(color, vec3(1.0), outline * 0.25), alpha * strength);
}
