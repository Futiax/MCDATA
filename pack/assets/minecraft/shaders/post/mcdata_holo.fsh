#version 330
#extension GL_ARB_separate_shader_objects : require

// MCDATA POC "holo" : projection 3D de schemas holographiques (style Litematica sans mod)
// via DDA voxel traversal + occlusion depth buffer.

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

vec3 voxelColor(int code, float pulse) {
    if (code == 1)  return vec3(0.72, 0.80, 0.86); // stone
    if (code == 2)  return vec3(0.95, 0.72, 0.35); // planks
    if (code == 3)  return vec3(0.70, 0.45, 0.22); // log
    if (code == 4)  return vec3(0.55, 0.92, 1.00); // glass
    if (code == 5)  return vec3(0.92, 0.42, 0.30); // brick
    if (code == 6)  return vec3(0.92, 0.96, 1.00); // white/quartz
    if (code == 7)  return vec3(0.30, 0.88, 0.42); // leaves/grass
    if (code == 8)  return vec3(1.00, 0.85, 0.20); // gold/glow
    if (code == 9)  return vec3(0.28, 0.55, 1.00); // blue/lapis
    if (code == 10) return vec3(0.65, 0.88, 0.86); // iron/prismarine
    if (code == 11) return vec3(0.74, 0.42, 0.98); // purple/obsidian
    if (code == 13) return mix(vec3(1.0, 0.12, 0.12), vec3(1.0, 0.55, 0.15), pulse); // wrong
    if (code == 14) return vec3(0.18, 0.95, 0.42); // correct
    return vec3(0.22, 0.86, 1.00);                 // generic cyan
}

int getVoxel(ivec3 c, ivec3 sz) {
    int i = (c.y * sz.z + c.z) * sz.x + c.x;
    int word = payloadU16(8 + (i >> 2));
    return (word >> ((i & 3) * 4)) & 15;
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

    // Lecture ModelViewMat (128..136, B=90) et ProjMat (137..140, B=91)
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

    int counter = stateU16(0);
    float timeSec = float(counter) * 0.05;
    float pulse = 0.5 + 0.5 * sin(timeSec * 6.0);

    vec3 origin = vec3(payloadI16(0), payloadI16(1), payloadI16(2)) / 256.0;
    int sxy = payloadU16(3);
    int szl = payloadU16(4);
    ivec3 sz = ivec3(sxy & 255, (sxy >> 8) & 255, szl & 255);
    int layerY = (szl >> 8) & 255;
    int matched = payloadU16(5);
    int total = max(payloadU16(6), 1);
    int flags = payloadU16(7);
    bool xray = (flags & 1) != 0;

    // HUD discret en bas a gauche (masque proprement la balise 128x128 + matrice)
    const int HUD_W = 148, HUD_H = 132;
    if (p.x < HUD_W && p.y < HUD_H) {
        vec3 hud = vec3(0.04, 0.07, 0.11);
        if (p.x == 0 || p.y == 0 || p.x == HUD_W - 1 || p.y == HUD_H - 1) {
            hud = vec3(0.18, 0.72, 0.92);
        }
        // Barre de progression
        float pct = clamp(float(matched) / float(total), 0.0, 1.0);
        if (p.x >= 12 && p.x < HUD_W - 12 && p.y >= 20 && p.y < 36) {
            float fx = float(p.x - 12) / float(HUD_W - 24);
            hud = fx <= pct ? mix(vec3(0.15, 0.75, 0.95), vec3(0.20, 0.95, 0.45), pct) : vec3(0.12, 0.16, 0.22);
        }
        // Mini-grille decorative + indicateur d'etat
        if (p.x >= 12 && p.x < 24 && p.y >= HUD_H - 24 && p.y < HUD_H - 12) {
            hud = matched >= total ? vec3(0.2, 0.95, 0.4) : vec3(0.2, 0.85, 1.0);
        }
        // Lignes scanline holographiques dans le panneau
        if (p.y >= 46 && p.y < HUD_H - 34 && p.x >= 12 && p.x < HUD_W - 12) {
            int gx = (p.x - 12) % 12;
            int gy = (p.y - 46) % 12;
            if (gx == 0 || gy == 0) hud = vec3(0.09, 0.22, 0.30);
        }
        fragColor = vec4(hud, 1.0);
        return;
    }

    vec3 outCol = baseCol;

    if (sz.x > 0 && sz.y > 0 && sz.z > 0 && sz.x <= 16 && sz.y <= 16 && sz.z <= 16) {
        vec2 ndc = (vec2(p) + 0.5) / screenSize * 2.0 - 1.0;
        vec3 viewRay = vec3(ndc.x * tanX, ndc.y * tanY, -1.0);
        float rayLen = length(viewRay);
        vec3 rd = normalize(transpose(MV) * viewRay);

        // Profondeur de la scene reelle
        float depth = texelFetch(MainDepthSampler, p, 0).r;
        float zView = viewDepth(depth, zNear, zFarRaw);
        float tScene = depthIsSky(depth, zFarRaw) ? 1e6 : zView * rayLen;

        // Intersection rayon / boite du schema en espace local
        vec3 lro = -origin;
        vec3 safeRd = mix(rd, vec3(1e-6), lessThan(abs(rd), vec3(1e-6)));
        vec3 invD = 1.0 / safeRd;
        vec3 t0 = (vec3(0.0) - lro) * invD;
        vec3 t1 = (vec3(sz) - lro) * invD;
        vec3 tMinV = min(t0, t1);
        vec3 tMaxV = max(t0, t1);
        float tEnter = max(max(tMinV.x, tMinV.y), max(tMinV.z, 0.0));
        float tExit = min(min(tMaxV.x, tMaxV.y), tMaxV.z);

        if (tExit > tEnter) {
            // Contour de la bounding box
            vec3 hitBox = lro + rd * tEnter;
            vec3 bEdge = min(abs(hitBox), abs(vec3(sz) - hitBox));
            float minB = min(bEdge.x, min(bEdge.y, bEdge.z));
            float midB = bEdge.x + bEdge.y + bEdge.z - minB - max(bEdge.x, max(bEdge.y, bEdge.z));
            if (midB < 0.035 && tEnter < tScene + 0.05) {
                outCol = mix(outCol, vec3(0.25, 0.90, 1.0), 0.55);
            }

            // DDA 3D
            float t = tEnter + 0.0005;
            vec3 pos = lro + rd * t;
            ivec3 cell = clamp(ivec3(floor(pos)), ivec3(0), sz - ivec3(1));
            ivec3 stepDir = ivec3(rd.x >= 0.0 ? 1 : -1, rd.y >= 0.0 ? 1 : -1, rd.z >= 0.0 ? 1 : -1);
            vec3 nextBoundary = vec3(cell) + vec3(stepDir.x > 0 ? 1.0 : 0.0, stepDir.y > 0 ? 1.0 : 0.0, stepDir.z > 0 ? 1.0 : 0.0);
            vec3 tMaxAxis = (nextBoundary - lro) * invD;
            vec3 tDelta = abs(invD);

            vec3 accCol = vec3(0.0);
            float accAlpha = 0.0;

            for (int iter = 0; iter < 54; iter++) {
                if (cell.x < 0 || cell.y < 0 || cell.z < 0 || cell.x >= sz.x || cell.y >= sz.y || cell.z >= sz.z) {
                    break;
                }
                if (layerY == 255 || cell.y == layerY) {
                    int code = getVoxel(cell, sz);
                    if (code != 0) {
                        bool occluded = t > tScene + 0.03;
                        if (!occluded || xray) {
                            vec3 hp = lro + rd * t;
                            vec3 f = clamp(hp - vec3(cell), 0.0, 1.0);
                            vec3 d = min(f, 1.0 - f);
                            float dMin = min(d.x, min(d.y, d.z));
                            float dMax = max(d.x, max(d.y, d.z));
                            float dMid = d.x + d.y + d.z - dMin - dMax;
                            float edge = 1.0 - smoothstep(0.03, 0.075, dMid);
                            float scan = 0.78 + 0.22 * sin(hp.y * 28.0 - timeSec * 5.0);

                            vec3 vc = voxelColor(code, pulse);
                            float a;
                            if (code == 14) {
                                // Bloc deja bien place : discret liseret vert
                                a = occluded ? edge * 0.20 : edge * 0.28;
                            } else if (code == 13) {
                                // Mauvais bloc : alerte rouge vif
                                a = occluded ? (0.22 + edge * 0.40) : (0.38 + edge * 0.50);
                            } else {
                                // Bloc a poser : hologramme translucide + aretes nettes
                                a = occluded ? ((0.12 * scan) + edge * 0.48) : ((0.22 * scan) + edge * 0.62);
                            }
                            if (a > 0.005) {
                                accCol += (1.0 - accAlpha) * vc * a;
                                accAlpha += (1.0 - accAlpha) * a;
                                if (accAlpha > 0.88) {
                                    break;
                                }
                            }
                        }
                    }
                }

                // Pas DDA suivant
                if (tMaxAxis.x < tMaxAxis.y && tMaxAxis.x < tMaxAxis.z) {
                    t = tMaxAxis.x;
                    tMaxAxis.x += tDelta.x;
                    cell.x += stepDir.x;
                } else if (tMaxAxis.y < tMaxAxis.z) {
                    t = tMaxAxis.y;
                    tMaxAxis.y += tDelta.y;
                    cell.y += stepDir.y;
                } else {
                    t = tMaxAxis.z;
                    tMaxAxis.z += tDelta.z;
                    cell.z += stepDir.z;
                }
                if (t > tExit) {
                    break;
                }
            }

            outCol = outCol * (1.0 - accAlpha) + accCol;
        }
    }

    fragColor = vec4(outCol, 1.0);
}
