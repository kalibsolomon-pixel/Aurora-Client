// Each curtain follows a closed, folded path around the observer. Integer
// harmonics keep both the folds and the fine rays continuous at +/- pi.
float auroraNoise(float x) {
    vec2 i = mod(floor(x) + vec2(0.0, 1.0), 1024.0);
    vec2 h = fract(i * 0.1031);
    h *= h + 33.33;
    h *= h + h;
    float f = fract(x);
    return mix(fract(h.x), fract(h.y), f * f * (3.0 - 2.0 * f));
}

vec3 curtain(float a, float y, float time, float layer, float quality, vec3 lower, vec3 upper) {
    float x = a + layer * 2.3;
    float bend = sin(3.0 * x + time) + 0.46 * cos(7.0 * x - 2.0 * time);
    float u = x + 0.13 * bend + 0.035 * sin(11.0 * x + time + bend)
              + y * (0.10 * cos(2.0 * x) - 0.07);
    float fold = sin(13.0 * u - time) + 0.42 * sin(27.0 * u + 2.0 * time);
    float base = 0.29 + 0.10 * sin(4.0 * u + time) + 0.05 * bend + 0.041 * fold + 0.006 * sin(73.0 * u + 2.0 * fold);
    base += layer == 1.0 ? 0.23 : (layer == 2.0 ? -0.10 : 0.0);
    float d = y - base;
    float width = 0.18 + 0.07 * sin(6.0 * u + 2.0 * time + fold);
    float h = max(0.0, d) / width;
    float mantle = smoothstep(-0.03, 0.022, d) * exp(-1.8 * h);
    float halo = exp(-abs(d) * 9.0);
    float edge = exp(-abs(d - 0.012) * 67.0);
    float flux = 0.57 + 0.30 * sin(9.0 * u + time + bend) + 0.17 * cos(21.0 * u - time);
    float rays = 0.75 + 0.50 * sin(54.0 * u + fold + 3.0 * time) * sin(31.0 * u - time);
    if (quality > 0.5) {
        // Fade subpixel rays into their mean to avoid shimmer as the camera moves.
        float texel = u * (1024.0 / 6.28318530718) + 3.0 * sin(17.0 * u + time);
        vec2 delta = abs(vec2(dFdx(texel), dFdy(texel)));
        float footprint = length(min(delta, abs(1024.0 - delta)));
        rays *= 1.0 + (auroraNoise(texel) - 0.5) * (1.0 - smoothstep(0.5, 1.6, footprint));
        if (quality > 1.5) {
            rays *= 1.0 + (auroraNoise(texel * 3.0) - 0.5) * (1.0 - smoothstep(0.2, 0.65, footprint));
        }
    }
    vec3 column = mix(lower, upper, smoothstep(0.15, 1.3, h));
    return flux * (column * (mantle * (0.45 + 0.85 * rays) + 0.24 * halo)
                 + lower * (0.48 * edge + 0.09 * halo)
                 + upper * smoothstep(0.25, 1.1, h) * exp(-0.83 * h) * rays * 0.68);
}

vec3 borealis(vec3 dir, float time, float glow, float quality, float palette) {
    float y = dir.y;
    float a = atan(dir.z, dir.x == 0.0 ? 0.000001 : dir.x);
    vec3 lower = vec3(0.18, 1.0, 0.49);
    vec3 upper = vec3(0.55, 0.26, 1.0);
    if (palette == 1.0) {
        lower = vec3(0.08, 0.89, 1.0);
        upper = vec3(0.26, 0.40, 1.0);
    } else if (palette == 2.0) {
        lower = vec3(0.61, 0.34, 1.0);
        upper = vec3(1.0, 0.25, 0.61);
    }
    vec3 light = curtain(a, y, time, 0.0, quality, lower, upper);
    if (quality > 0.5) light += 0.65 * curtain(a, y, -time, 1.0, quality, mix(lower, upper, 0.38), upper);
    if (quality > 1.5) light += 0.48 * curtain(a, y, time, 2.0, quality, lower, upper);
    vec3 night = mix(vec3(0.052, 0.15, 0.24), vec3(0.012, 0.019, 0.076), smoothstep(0.0, 0.73, y));
    light *= smoothstep(0.02, 0.19, y) * (1.0 - smoothstep(0.75, 0.995, y));
    return night + (1.0 - night) * (1.0 - exp(-light * glow * 2.05));
}
