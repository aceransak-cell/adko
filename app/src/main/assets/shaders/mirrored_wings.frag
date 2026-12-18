#version 300 es
precision highp float;

in vec2 vUv;
out vec4 fragColor;

uniform sampler2D uSourceTex;
uniform float uAspectRatio;
uniform float uCoreHalfExtent;
uniform float uSeamHalfWidth;
uniform float uBlurMaxRadius;
uniform int uFallbackVertical;

vec2 mirrorWingUv(vec2 uv) {
    vec2 p = uv;
    if (uFallbackVertical == 0) {
        float edge = uv.x < 0.5 ? (0.5 - uCoreHalfExtent) : (0.5 + uCoreHalfExtent);
        float wingDistance = abs(uv.x - edge);
        float sourceX = (uv.x < 0.5)
            ? edge + wingDistance
            : edge - wingDistance;
        p.x = clamp(sourceX, 0.002, 0.998);
    } else {
        float edge = uv.y < 0.5 ? (0.5 - uCoreHalfExtent) : (0.5 + uCoreHalfExtent);
        float wingDistance = abs(uv.y - edge);
        float sourceY = (uv.y < 0.5)
            ? edge + wingDistance
            : edge - wingDistance;
        p.y = clamp(sourceY, 0.002, 0.998);
    }
    return p;
}

vec3 sampleWingBlur(vec2 uv, float radius) {
    vec2 axis = (uFallbackVertical == 0) ? vec2(1.0, 0.0) : vec2(0.0, 1.0);
    vec2 texel = 1.0 / vec2(textureSize(uSourceTex, 0));
    vec3 sum = vec3(0.0);
    float weights = 0.0;

    // Seven-tap separable Gaussian approximation. Blur is sampled only for wings.
    for (int i = -3; i <= 3; ++i) {
        float fi = float(i);
        float weight = exp(-0.5 * fi * fi / 2.25);
        vec2 sampleUv = clamp(uv + axis * texel * radius * fi, vec2(0.002), vec2(0.998));
        sum += texture(uSourceTex, sampleUv).rgb * weight;
        weights += weight;
    }
    return sum / max(weights, 0.00001);
}

void main() {
    float coordinate = (uFallbackVertical == 0) ? vUv.x : vUv.y;
    float distanceFromCenter = abs(coordinate - 0.5);

    // Keep the source's central region untouched, including calligraphy.
    float seam = smoothstep(
        uCoreHalfExtent - uSeamHalfWidth,
        uCoreHalfExtent + uSeamHalfWidth,
        distanceFromCenter
    );

    float wingProgress = clamp(
        (distanceFromCenter - uCoreHalfExtent) / max(0.5 - uCoreHalfExtent, 0.0001),
        0.0,
        1.0
    );

    vec3 core = texture(uSourceTex, vUv).rgb;
    vec2 mirroredUv = mirrorWingUv(vUv);
    float blurRadiusPixels = mix(0.35, uBlurMaxRadius, wingProgress);
    vec3 wing = sampleWingBlur(mirroredUv, blurRadiusPixels);

    fragColor = vec4(mix(core, wing, seam), 1.0);
}
