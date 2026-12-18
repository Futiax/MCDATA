#version 330
#extension GL_ARB_separate_shader_objects : require

// MCDATA POC "sonar" : onde sonar 3D sur la geometrie du monde (depth buffer) + marqueurs 3D
// d'entites et minerais + radar tactique circulaire en bas a gauche.

uniform sampler2D SrcSampler;
uniform sampler2D MainDepthSampler;
uniform sampler2D StateSampler;

layout(location = 0) out vec4 fragColor;

// Distance de vue (le long de -Z) depuis le depth buffer, quelle que soit la convention de
// projection du client. text.vsh envoie zNear/zFar calcules avec la formule OpenGL (NDC z dans
// [-1, 1]) : sur une projection "zero a un" (Vulkan, glClipControl) cette formule donne
// zNear ~ n/2 (Minecraft : n = 0.05) au lieu de n, et en reversed-Z elle donne zFar ~ n.
// Avec la mauvaise formule les distances sortent ~2x trop courtes et tout passe "derriere" le decor.
bool depthReversed(float zFarRaw) {
    return zFarRaw < 1.0;
}

bool depthIsSky(float depth, float zFarRaw) {
    return depthReversed(zFarRaw) ? depth <= 0.000001 : depth >= 0.9999;
}

float viewDepth(float depth, float zNearGl, float zFarRaw) {
    if (depthReversed(zFarRaw)) {
        return zNearGl / max(depth, 0.000001);
    }
    float f = max(zFarRaw, 16.0);
    if (zNearGl < 0.0375) {
        float n = 2.0 * f * zNearGl / (f + zNearGl);
        return n * f / max(f - depth * (f - n), 0.0001);
    }
    float n = zNearGl;
    float zNdc = depth * 2.0 - 1.0;
    return (2.0 * n * f) / max(f + n - zNdc * (f - n), 0.0001);
}

int stateU16(int idx) {
    vec4 s = texelFetch(StateSampler, ivec2(idx & 63, idx >> 6), 0);
    return int(round(s.r * 255.0)) + int(round(s.g * 255.0)) * 256;
}

int payloadU16(int j) {
    return stateU16(6 + j);
}

int payloadI16(int j) {
    int v = payloadU16(j);
    return v >= 32768 ? v - 65536 : v;
}

ivec3 rgbAt(int x, int y) {
    return ivec3(round(texelFetch(SrcSampler, ivec2(x, y), 0).rgb * 255.0));
}



vec3 targetColor(int type) {
    if (type == 0) return vec3(0.20, 0.90, 1.00); // joueur
    if (type == 1) return vec3(1.00, 0.22, 0.22); // hostile
    if (type == 2) return vec3(0.28, 0.95, 0.42); // passif
    if (type == 3) return vec3(0.15, 1.00, 0.95); // diamant / emeraude
    if (type == 5) return vec3(0.92, 0.78, 0.66); // fer
    if (type == 6) return vec3(1.00, 0.50, 0.22); // cuivre
    if (type == 7) return vec3(1.00, 0.10, 0.35); // redstone
    if (type == 8) return vec3(0.25, 0.42, 1.00); // lapis
    if (type == 9) return vec3(0.55, 0.55, 0.60); // charbon
    return vec3(1.00, 0.80, 0.18);                // or / debris (4)
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec2 screenSize = vec2(textureSize(SrcSampler, 0));
    vec3 baseCol = texelFetch(SrcSampler, p, 0).rgb;

    bool valid = texelFetch(StateSampler, ivec2(0, 0), 0).b > 0.5;
    if (!valid) {
        fragColor = vec4(baseCol, 1.0);
        return;
    }

    float m[9];
    bool matOk = true;
    for (int k = 0; k < 9; k++) {
        ivec3 c = rgbAt(128 + k, 0);
        matOk = matOk && (c.b == 90);
        m[k] = float(c.r * 256 + c.g) / 32767.5 - 1.0;
    }
    if (!matOk) {
        fragColor = vec4(baseCol, 1.0);
        return;
    }
    mat3 MV = mat3(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]);

    float tanY = 0.7002;
    float tanX = tanY * (screenSize.x / max(screenSize.y, 1.0));
    float zNear = 0.05;
    float zFar = 512.0;
    float zFarRaw = 512.0;
    ivec3 p0 = rgbAt(137, 0);
    if (p0.b == 91) {
        ivec3 p1 = rgbAt(138, 0);
        ivec3 p2 = rgbAt(139, 0);
        ivec3 p3 = rgbAt(140, 0);
        tanX  = float(p0.r * 256 + p0.g) / 65535.0 * 8.0;
        tanY  = float(p1.r * 256 + p1.g) / 65535.0 * 8.0;
        zNear = max(float(p2.r * 256 + p2.g) / 65535.0 * 4.0, 0.01);
        zFarRaw = float(p3.r * 256 + p3.g) / 65535.0 * 8192.0;
        zFar  = max(zFarRaw, 16.0);
    }

    float pulseRadius = float(payloadU16(0)) / 256.0;
    float maxRange = max(float(payloadU16(1)) / 256.0, 4.0);
    float pulseIntensity = float(payloadU16(2)) / 65535.0;
    int targetCount = min(payloadU16(3), 64);

    // 1. Radar tactique circulaire en bas a gauche (couvre la balise 128x128 + matrice)
    const int RAD_W = 148, RAD_H = 138;
    if (p.x < RAD_W && p.y < RAD_H) {
        vec2 center = vec2(74.0, 69.0);
        float radius = 60.0;
        vec2 dp = vec2(p) - center;
        float r = length(dp);

        vec3 hud = vec3(0.02, 0.05, 0.07);
        if (r <= radius + 2.0) {
            if (r > radius) {
                hud = vec3(0.15, 0.78, 0.90);
            } else {
                // Cercles concentriques + axes
                float rn = r / radius;
                if (abs(rn - 0.25) < 0.012 || abs(rn - 0.5) < 0.012 || abs(rn - 0.75) < 0.012) {
                    hud = vec3(0.06, 0.22, 0.28);
                }
                if (abs(dp.x) < 0.8 || abs(dp.y) < 0.8) {
                    hud = vec3(0.06, 0.20, 0.25);
                }
                // Cone FOV vers le haut du radar
                if (dp.y > 0.0 && abs(dp.x) < dp.y * tanX) {
                    hud += vec3(0.02, 0.07, 0.09);
                }
                // Onde sonar sur le radar
                float pr = (pulseRadius / maxRange) * radius;
                float dRing = abs(r - pr);
                if (dRing < 2.2) {
                    hud += vec3(0.10, 0.85, 1.0) * (1.0 - dRing / 2.2) * pulseIntensity;
                }
                // Blips des cibles orientes selon la camera client
                vec3 fwd3 = -vec3(m[2], m[5], m[8]);
                vec2 fwdXZ = vec2(fwd3.x, fwd3.z);
                float fl = length(fwdXZ);
                fwdXZ = fl > 0.001 ? fwdXZ / fl : vec2(0.0, 1.0);
                vec2 rightXZ = vec2(-fwdXZ.y, fwdXZ.x);

                for (int i = 0; i < targetCount; i++) {
                    int base = 4 + i * 4;
                    float dx = float(payloadI16(base)) / 64.0;
                    float dy = float(payloadI16(base + 1)) / 64.0;
                    float dz = float(payloadI16(base + 2)) / 64.0;
                    int type = payloadU16(base + 3) & 15;
                    // Le blip n'apparait qu'une fois touche par l'onde
                    if (length(vec3(dx, dy, dz)) > pulseRadius) {
                        continue;
                    }
                    vec2 relXZ = vec2(dx, dz);
                    // En coordonnees radar : +Y = devant (fwd), +X = droite (right)
                    vec2 radarPos = vec2(dot(relXZ, rightXZ), dot(relXZ, fwdXZ)) / maxRange * radius;
                    float bd = length(dp - radarPos);
                    if (bd < 3.0) {
                        vec3 tc = targetColor(type);
                        float glow = smoothstep(3.0, 0.8, bd);
                        hud = mix(hud, tc, glow);
                    }
                }
                // Point central (le joueur)
                if (r < 2.5) {
                    hud = vec3(1.0);
                }
            }
        }
        fragColor = vec4(hud, 1.0);
        return;
    }

    vec3 outCol = baseCol;

    // 2. Onde sonar 3D sur la geometrie reelle via le depth buffer
    vec2 ndc = (vec2(p) + 0.5) / screenSize * 2.0 - 1.0;
    vec3 viewRay = vec3(ndc.x * tanX, ndc.y * tanY, -1.0);
    float rayLen = length(viewRay);

    float depth = texelFetch(MainDepthSampler, p, 0).r;
    float zView = viewDepth(depth, zNear, zFarRaw);
    float dist = zView * rayLen;

    if (!depthIsSky(depth, zFarRaw) && pulseIntensity > 0.01 && dist < maxRange + 4.0) {
        // Detection de contours de profondeur pour faire ressortir les aretes des blocs
        float zR = viewDepth(texelFetch(MainDepthSampler, min(p + ivec2(1, 0), ivec2(screenSize) - 1), 0).r, zNear, zFarRaw);
        float zL = viewDepth(texelFetch(MainDepthSampler, max(p - ivec2(1, 0), ivec2(0)), 0).r, zNear, zFarRaw);
        float zU = viewDepth(texelFetch(MainDepthSampler, min(p + ivec2(0, 1), ivec2(screenSize) - 1), 0).r, zNear, zFarRaw);
        float zD = viewDepth(texelFetch(MainDepthSampler, max(p - ivec2(0, 1), ivec2(0)), 0).r, zNear, zFarRaw);
        float edge = clamp((abs(zR - zL) + abs(zU - zD)) / max(zView * 0.12, 0.08), 0.0, 1.0);

        float dWave = dist - pulseRadius;
        float leading = exp(-pow(dWave / 0.65, 2.0));
        float trail = (dWave < 0.0 && dWave > -7.5) ? (1.0 + dWave / 7.5) * 0.35 : 0.0;
        float wave = (leading + trail * (0.35 + edge * 1.6)) * pulseIntensity;

        // Leger assombrissement tactique + lueur cyan du sonar
        vec3 sonarCol = mix(vec3(0.05, 0.72, 0.95), vec3(0.65, 1.00, 1.00), leading);
        outCol = mix(outCol, outCol * 0.65 + sonarCol, clamp(wave * 0.85, 0.0, 0.9));
    }

    // 3. Marqueurs 3D projetes dans l'espace monde (visibles meme a travers les murs au passage de l'onde)
    for (int i = 0; i < targetCount; i++) {
        int base = 4 + i * 4;
        vec3 rel = vec3(payloadI16(base), payloadI16(base + 1), payloadI16(base + 2)) / 64.0;
        int type = payloadU16(base + 3) & 15;

        vec3 v = MV * rel;
        if (v.z >= -0.25) {
            continue;
        }
        float tDist = length(rel);
        vec2 projNdc = vec2(v.x / (-v.z * tanX), v.y / (-v.z * tanY));
        if (abs(projNdc.x) > 1.08 || abs(projNdc.y) > 1.08) {
            continue;
        }
        vec2 projPx = (projNdc * 0.5 + 0.5) * screenSize;
        vec2 dp = vec2(p) - projPx;

        float szPx = clamp(220.0 / max(-v.z, 1.5), 7.0, 22.0);
        if (abs(dp.x) > szPx * 1.6 + 3.0 || abs(dp.y) > szPx * 1.6 + 3.0) {
            continue;
        }

        // La cible n'apparait que quand l'onde l'atteint (jusqu'a la prochaine onde), avec un
        // eclat a l'impact puis un fondu vers un niveau de rappel.
        float waveDiff = pulseRadius - tDist;
        if (waveDiff < 0.0) {
            continue;
        }
        float reveal = clamp(1.0 - waveDiff / 14.0, 0.35, 1.0);
        bool occluded = (-v.z > zView + 0.4);
        float alpha = occluded ? reveal * 0.80 : max(reveal, 0.60);
        szPx *= 1.0 + 0.6 * exp(-waveDiff * 1.5);

        // Losange + coins tactiques
        float manhattan = abs(dp.x) + abs(dp.y);
        bool diamond = abs(manhattan - szPx) < 1.6;
        bool centerDot = length(dp) < 2.2;
        if (diamond || centerDot) {
            vec3 tc = targetColor(type);
            outCol = mix(outCol, tc, alpha);
        }
    }

    fragColor = vec4(outCol, 1.0);
}
