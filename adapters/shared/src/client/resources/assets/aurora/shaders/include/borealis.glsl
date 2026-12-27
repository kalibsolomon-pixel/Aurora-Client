// Each curtain follows a closed, folded path around the observer. Integer
// harmonics keep both the folds and the fine rays continuous at +/- pi.
const float AURORA_INV_2PI = 0.15915494309;
const float AURORA_LOG2E = 1.44269504089;

float auroraNoise(float x) {
    float fl = floor(x);
    vec2 i = fract((fl + vec2(0.0, 1.0)) * (1.0 / 1024.0)) * 1024.0;
    vec2 h = fract(i * 0.1031);
    h *= h + 33.33;
    h *= h + h;
    float f = x - fl;
    return mix(fract(h.x), fract(h.y), f * f * (3.0 - 2.0 * f));
}

// Returns scalar (lowerWeight, upperWeight) so all curtains combine before RGB expansion.
// grad = (da/dX, da/dY, dy/dX, dy/dY) supplies the screen-space angular derivative for
// exact per-curtain fine-ray anti-aliasing without depending on dome-texture derivatives.
vec2 curtainWeights(float a, float y, float time, float layerPhase, float baseOffset,
                    float quality, vec4 grad) {
    float x = a + layerPhase;
    float bend = sin(3.0 * x + time) + 0.46 * cos(7.0 * x - 2.0 * time);
    float u = x + 0.13 * bend + 0.035 * sin(11.0 * x + time + bend)
            + y * (0.10 * cos(2.0 * x) - 0.07);
    float fold = sin(13.0 * u - time) + 0.42 * sin(27.0 * u + 2.0 * time);
    float base = baseOffset + 0.10 * sin(4.0 * u + time) + 0.05 * bend + 0.041 * fold
               + 0.006 * sin(73.0 * u + 2.0 * fold);
    float d = y - base;
    if (d < -0.60) return vec2(0.0);

    float flux = 0.57 + 0.30 * sin(9.0 * u + time + bend) + 0.17 * cos(21.0 * u - time);
    float halo = exp2(-12.984255 * abs(d));
    float edge = exp2(-96.660568 * abs(d - 0.012));

    // Below d = -0.03, both mantle and upper vanish (h = 0), so rays/noise are unused.
    if (d <= -0.03) {
        return vec2(flux * (0.48 * edge + 0.33 * halo), 0.0);
    }

    float width = 0.18 + 0.07 * sin(6.0 * u + 2.0 * time + fold);
    float h = max(0.0, d) / width;
    float eUp = exp2(-1.1974368 * h);
    float eMan = (eUp * eUp) * max(0.55, 1.0 - h * (0.14 - 0.0098 * h));
    float mantle = smoothstep(-0.03, 0.022, d) * eMan;
    float rays = 0.75 + 0.50 * sin(54.0 * u + fold + 3.0 * time) * sin(31.0 * u - time);

#ifdef AURORA_QUALITY
    #if AURORA_QUALITY > 0
    float bp = 3.0 * cos(3.0 * x + time) - 3.22 * sin(7.0 * x - 2.0 * time);
    float ua = 1.0 + 0.13 * bp + 0.035 * cos(11.0 * x + time + bend) * (11.0 + bp) - 0.20 * y * sin(2.0 * x);
    float uy = 0.10 * cos(2.0 * x) - 0.07;
    float tu = 1024.0 * AURORA_INV_2PI + 51.0 * cos(17.0 * u + time);
    float footprint = length(tu * (ua * grad.xy + uy * grad.zw));
    float fade1 = 1.0 - smoothstep(0.5, 1.6, footprint);
    if (fade1 > 0.0) {
        float texel = u * (1024.0 * AURORA_INV_2PI) + 3.0 * sin(17.0 * u + time);
        rays *= 1.0 + (auroraNoise(texel) - 0.5) * fade1;
        #if AURORA_QUALITY > 1
        float fade2 = 1.0 - smoothstep(0.2, 0.65, footprint);
        if (fade2 > 0.0) {
            rays *= 1.0 + (auroraNoise(texel * 3.0) - 0.5) * fade2;
        }
        #endif
    }
    #endif
#else
    if (quality > 0.5) {
        float bp = 3.0 * cos(3.0 * x + time) - 3.22 * sin(7.0 * x - 2.0 * time);
        float ua = 1.0 + 0.13 * bp + 0.035 * cos(11.0 * x + time + bend) * (11.0 + bp) - 0.20 * y * sin(2.0 * x);
        float uy = 0.10 * cos(2.0 * x) - 0.07;
        float tu = 1024.0 * AURORA_INV_2PI + 51.0 * cos(17.0 * u + time);
        float footprint = length(tu * (ua * grad.xy + uy * grad.zw));
        float fade1 = 1.0 - smoothstep(0.5, 1.6, footprint);
        if (fade1 > 0.0) {
            float texel = u * (1024.0 * AURORA_INV_2PI) + 3.0 * sin(17.0 * u + time);
            rays *= 1.0 + (auroraNoise(texel) - 0.5) * fade1;
            if (quality > 1.5) {
                float fade2 = 1.0 - smoothstep(0.2, 0.65, footprint);
                if (fade2 > 0.0) {
                    rays *= 1.0 + (auroraNoise(texel * 3.0) - 0.5) * fade2;
                }
            }
        }
    }
#endif

    float tCol = smoothstep(0.15, 1.3, h);
    float colWeight = mantle * (0.45 + 0.85 * rays) + 0.24 * halo;
    float wLower = flux * (colWeight * (1.0 - tCol) + 0.48 * edge + 0.09 * halo);
    float wUpper = flux * (colWeight * tCol + smoothstep(0.25, 1.1, h) * eUp * rays * 0.68);
    return vec2(wLower, wUpper);
}

vec3 borealisCore(vec3 dir, float time, float glow, float quality,
                  vec4 grad, vec3 lower, vec3 upper) {
    float y = dir.y;
    vec3 night = mix(vec3(0.052, 0.15, 0.24), vec3(0.012, 0.019, 0.076), smoothstep(0.0, 0.73, y));
    if (y <= 0.02 || y >= 0.995 || glow <= 0.0) {
        return night;
    }

    float a = atan(dir.z, dir.x == 0.0 ? 0.000001 : dir.x);
    vec2 w = curtainWeights(a, y, time, 0.0, 0.29, quality, grad);
#ifdef AURORA_QUALITY
    #if AURORA_QUALITY > 0
    vec2 w1 = curtainWeights(a, y, -time, 2.3, 0.52, quality, grad);
    // Layer 1 uses lower1 = mix(lower, upper, 0.38) scaled by 0.65.
    w.x += 0.403 * w1.x;
    w.y += 0.247 * w1.x + 0.65 * w1.y;
    #endif
    #if AURORA_QUALITY > 1
    w += 0.48 * curtainWeights(a, y, time, 4.6, 0.19, quality, grad);
    #endif
#else
    if (quality > 0.5) {
        vec2 w1 = curtainWeights(a, y, -time, 2.3, 0.52, quality, grad);
        w.x += 0.403 * w1.x;
        w.y += 0.247 * w1.x + 0.65 * w1.y;
    }
    if (quality > 1.5) {
        w += 0.48 * curtainWeights(a, y, time, 4.6, 0.19, quality, grad);
    }
#endif

    float mask = smoothstep(0.02, 0.19, y) * (1.0 - smoothstep(0.75, 0.995, y));
    vec3 light = (w.x * lower + w.y * upper) * mask;
    return night + (1.0 - night) * (1.0 - exp2(-light * (glow * (2.05 * AURORA_LOG2E))));
}

// Bake entry point: analytic per-curtain footprint from effective screen pixel angle
// (scaled by 0.65 to match off-center perspective compression across the viewport).
vec3 borealisBake(vec3 dir, float time, float glow, float quality,
                  float pixelRad, float cosElev, vec3 lower, vec3 upper) {
    float p = 0.65 * pixelRad;
    vec4 grad = vec4(p / max(cosElev, 1e-3), 0.0, 0.0, p * cosElev);
    return borealisCore(dir, time, glow, quality, grad, lower, upper);
}

// Direct full-res entry point (used as fallback if the dome cache is unavailable).
vec3 borealisLit(vec3 dir, float time, float glow, float quality, vec3 lower, vec3 upper) {
    vec4 grad = vec4(0.0);
#ifdef AURORA_QUALITY
    #if AURORA_QUALITY > 0
    vec2 dxz_dx = dFdx(dir.xz);
    vec2 dxz_dy = dFdy(dir.xz);
    float r2 = max(1e-6, dot(dir.xz, dir.xz));
    vec2 tang = vec2(-dir.z, dir.x) / r2;
    grad = vec4(dot(tang, dxz_dx), dot(tang, dxz_dy), dFdx(dir.y), dFdy(dir.y));
    #endif
#else
    vec2 dxz_dx = dFdx(dir.xz);
    vec2 dxz_dy = dFdy(dir.xz);
    vec2 dy_dxy = vec2(dFdx(dir.y), dFdy(dir.y));
    if (quality > 0.5) {
        float r2 = max(1e-6, dot(dir.xz, dir.xz));
        vec2 tang = vec2(-dir.z, dir.x) / r2;
        grad = vec4(dot(tang, dxz_dx), dot(tang, dxz_dy), dy_dxy.x, dy_dxy.y);
    }
#endif
    return borealisCore(dir, time, glow, quality, grad, lower, upper);
}

// Public preview-generator entry point (no defines, no bound textures).
vec3 borealis(vec3 dir, float time, float glow, float quality, float palette) {
    vec3 lower = vec3(0.18, 1.0, 0.49);
    vec3 upper = vec3(0.55, 0.26, 1.0);
    if (palette == 1.0) {
        lower = vec3(0.08, 0.89, 1.0);
        upper = vec3(0.26, 0.40, 1.0);
    } else if (palette == 2.0) {
        lower = vec3(0.61, 0.34, 1.0);
        upper = vec3(1.0, 0.25, 0.61);
    }
    return borealisLit(dir, time, glow, quality, lower, upper);
}
