#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D InputTexture;
uniform sampler2D HistoryTexture;
layout(std140) uniform PostParams {
    vec4 Params; // x = history weight (negative for Natural), y = saturation, zw = camera exposure in UV units
};
layout(location = 0) in vec2 vUv;
layout(location = 0) out vec4 fragColor;
void main() {
    vec4 cur = texture(InputTexture, vUv);
    vec3 rgb = cur.rgb;
    if (dot(Params.zw, Params.zw) > 0.0) {
        // Centered shutter, triangular weighting. Only samples the current world frame.
        vec2 stepUv = Params.zw / 6.0;
        rgb *= 4.0;
        for (int i = 1; i <= 3; ++i) {
            vec2 offset = stepUv * float(i);
            rgb += (4.0 - float(i)) * (texture(InputTexture, vUv + offset).rgb
                                    + texture(InputTexture, vUv - offset).rgb);
        }
        rgb *= 0.0625;
    }
    // Hybrid combines the current shutter sample with the previous result.
    float weight = abs(Params.x);
    if (weight > 0.0001) {
        vec3 hist = texture(HistoryTexture, vUv).rgb;
        if (Params.x < 0.0) {
            // Natural: fade old detail faster at moving edges to limit double images.
            vec3 delta = abs(rgb - hist);
            float contrast = max(delta.r, max(delta.g, delta.b));
            weight = mix(weight, weight * weight, smoothstep(0.08, 0.45, contrast));
        }
        rgb = mix(rgb, hist, weight);
    }
    if (abs(Params.y - 1.0) > 0.0001) {
        float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
        rgb = clamp(mix(vec3(luma), rgb, Params.y), 0.0, 1.0);
    }
    fragColor = vec4(rgb, cur.a);
}
