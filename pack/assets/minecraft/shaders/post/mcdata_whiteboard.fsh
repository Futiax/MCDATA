#version 330
#extension GL_ARB_separate_shader_objects : require

// MCDATA POC "whiteboard" : tableau blanc collaboratif 64x48 en 3D (avec occlusion depth buffer)
// + curseur de visee temps reel + palette 16 couleurs en bas a gauche.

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

const vec3 PALETTE[16] = vec3[16](
    vec3(0.96, 0.97, 0.98), // 0: white (fond)
    vec3(0.08, 0.09, 0.11), // 1: black
    vec3(0.90, 0.18, 0.20), // 2: red
    vec3(0.14, 0.72, 0.30), // 3: green
    vec3(0.16, 0.45, 0.95), // 4: blue
    vec3(0.98, 0.82, 0.14), // 5: yellow
    vec3(0.10, 0.82, 0.88), // 6: cyan
    vec3(0.88, 0.24, 0.78), // 7: magenta
    vec3(0.96, 0.50, 0.12), // 8: orange
    vec3(0.55, 0.24, 0.88), // 9: purple
    vec3(0.98, 0.58, 0.74), // 10: pink
    vec3(0.54, 0.90, 0.18), // 11: lime
    vec3(0.50, 0.54, 0.58), // 12: gray
    vec3(0.52, 0.32, 0.18), // 13: brown
    vec3(0.10, 0.18, 0.48), // 14: navy
    vec3(0.82, 0.92, 0.98)  // 15: light blue
);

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

int boardPixel(int x, int y) {
    int idx = y * 64 + x;
    int word = payloadU16(13 + (idx >> 2));
    return (word >> ((idx & 3) * 4)) & 15;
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

    int brushInfo = payloadU16(11);
    int brushColor = brushInfo & 15;
    int brushSize = clamp((brushInfo >> 8) & 15, 1, 3);
    // Outil (objet en main) : 0 pinceau carre, 1 baton (pixel), 2 brosse (disque r=3),
    // 3 seau (remplissage), 4 seau d'eau (tout effacer), 5 baguette de breeze (trait en 2 clics)
    int brushTool = (brushInfo >> 4) & 15;
    int lineStart = payloadU16(12); // 0xFFFF = pas de point de depart en attente

    // Palette 4x4 en bas a gauche (masque proprement la balise 128x128 + matrice)
    const int HUD_W = 148, HUD_H = 132;
    if (p.x < HUD_W && p.y < HUD_H) {
        vec3 hud = vec3(0.08, 0.09, 0.12);
        if (p.x == 0 || p.y == 0 || p.x == HUD_W - 1 || p.y == HUD_H - 1) {
            hud = vec3(0.45, 0.50, 0.58);
        }
        int gx = p.x - 10;
        int gy = p.y - 10;
        if (gx >= 0 && gx < 128 && gy >= 0 && gy < 112) {
            int colIdx = gx / 32;
            int rowIdx = 3 - (gy / 28);
            int lx = gx % 32;
            int ly = gy % 28;
            int cid = rowIdx * 4 + colIdx;
            if (lx >= 3 && lx < 29 && ly >= 3 && ly < 25) {
                hud = PALETTE[cid];
            } else if (cid == brushColor) {
                hud = vec3(1.0, 0.92, 0.25);
            }
        }
        fragColor = vec4(hud, 1.0);
        return;
    }

    vec3 outCol = baseCol;

    vec3 center = vec3(payloadI16(0), payloadI16(1), payloadI16(2)) / 256.0;
    vec3 rightAxis = normalize(vec3(payloadI16(3), payloadI16(4), payloadI16(5)) / 16384.0);
    vec3 upAxis = normalize(vec3(payloadI16(6), payloadI16(7), payloadI16(8)) / 16384.0);
    vec3 normal = normalize(cross(rightAxis, upAxis));
    float halfW = float(payloadU16(9)) / 256.0;
    float halfH = float(payloadU16(10)) / 256.0;

    if (halfW > 0.1 && halfH > 0.1) {
        vec2 ndc = (vec2(p) + 0.5) / screenSize * 2.0 - 1.0;
        vec3 viewRay = vec3(ndc.x * tanX, ndc.y * tanY, -1.0);
        float rayLen = length(viewRay);
        vec3 rd = normalize(transpose(MV) * viewRay);

        float denom = dot(rd, normal);
        if (abs(denom) > 1e-4) {
            float tHit = dot(center, normal) / denom;
            if (tHit > 0.15) {
                // Occlusion depth buffer
                float depth = texelFetch(MainDepthSampler, p, 0).r;
                float zView = viewDepth(depth, zNear, zFarRaw);
                float tScene = depthIsSky(depth, zFarRaw) ? 1e6 : zView * rayLen;

                if (tHit < tScene + 0.02) {
                    vec3 hit = rd * tHit - center;
                    float u = dot(hit, rightAxis);
                    float v = dot(hit, upAxis);

                    float border = 0.09;
                    if (abs(u) <= halfW + border && abs(v) <= halfH + border) {
                        if (abs(u) <= halfW && abs(v) <= halfH) {
                            // Coordonnees normalisees [0,1] -> pixel (0..63, 0..47)
                            float fu = (u / halfW) * 0.5 + 0.5;
                            float fv = 0.5 - (v / halfH) * 0.5;
                            int px = clamp(int(floor(fu * 64.0)), 0, 63);
                            int py = clamp(int(floor(fv * 48.0)), 0, 47);

                            vec3 c = PALETTE[boardPixel(px, py)];

                            // Legere grille de tableau blanc
                            vec2 cellFrac = fract(vec2(fu * 64.0, fv * 48.0));
                            if (cellFrac.x < 0.04 || cellFrac.y < 0.04) {
                                c *= 0.97;
                            }

                            // Curseur temps reel calcule cote client depuis le rayon central
                            vec3 centerRd = normalize(transpose(MV) * vec3(0.0, 0.0, -1.0));
                            float cDen = dot(centerRd, normal);
                            if (abs(cDen) > 1e-4) {
                                float ct = dot(center, normal) / cDen;
                                if (ct > 0.15) {
                                    vec3 ch = centerRd * ct - center;
                                    float cu = (dot(ch, rightAxis) / halfW) * 0.5 + 0.5;
                                    float cv = 0.5 - (dot(ch, upAxis) / halfH) * 0.5;
                                    if (cu >= 0.0 && cu <= 1.0 && cv >= 0.0 && cv <= 1.0) {
                                        vec2 here = vec2(fu * 64.0, fv * 48.0);
                                        vec2 aim = floor(vec2(cu * 64.0, cv * 48.0)) + 0.5;
                                        vec2 diffPx = abs(here - aim);
                                        vec3 cursorCol = PALETTE[brushColor] * 0.5 + vec3(0.5, 0.1, 0.1);
                                        bool ring;
                                        if (brushTool == 2) {
                                            ring = abs(length(here - aim) - 3.5) < 0.22;
                                        } else if (brushTool == 3 || brushTool == 4) {
                                            ring = (diffPx.x < 0.15 && diffPx.y < 2.2) || (diffPx.y < 0.15 && diffPx.x < 2.2);
                                        } else {
                                            float rBrush = (brushTool == 1 || brushTool == 5) ? 0.5 : float(brushSize) - 0.5;
                                            ring = abs(max(diffPx.x, diffPx.y) - rBrush) < 0.18;
                                        }
                                        // Apercu du trait de la baguette : du point de depart au curseur
                                        if (brushTool == 5 && lineStart != 65535) {
                                            vec2 a = vec2(float(lineStart & 255), float(lineStart >> 8)) + 0.5;
                                            vec2 ab = aim - a;
                                            float h = clamp(dot(here - a, ab) / max(dot(ab, ab), 0.0001), 0.0, 1.0);
                                            if (length(here - a - ab * h) < 0.5) {
                                                c = mix(c, PALETTE[brushColor], 0.55);
                                            }
                                            if (length(here - a) < 0.9) {
                                                ring = true;
                                            }
                                        }
                                        if (ring) {
                                            c = mix(c, cursorCol, 0.85);
                                        }
                                    }
                                }
                            }
                            outCol = c;
                        } else {
                            // Cadre aluminium du tableau
                            float edgeShade = 0.68 + 0.18 * (v / (halfH + border));
                            outCol = vec3(edgeShade * 0.85, edgeShade * 0.88, edgeShade * 0.92);
                        }
                    }
                }
            }
        }
    }

    fragColor = vec4(outCol, 1.0);
}
