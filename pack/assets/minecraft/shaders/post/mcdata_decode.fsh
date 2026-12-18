#version 330
#extension GL_ARB_separate_shader_objects : require

// MCDATA decode pass : decode la balise 128x128 (coin bas-gauche) en une texture 64x64.
// Le pixel (x, y) recoit la valeur uint16 numero (y * 64 + x) a partir du texel 4 :
//   idx 0..1 : counter (uint32)
//   idx 2..3 : yaw serveur (int32)
//   idx 4..5 : pitch serveur (int32)
//   idx 6+   : payload[0..] (uint16)
// Stocke en R = octet bas, G = octet haut, B = 1.0 si signature valide.

uniform sampler2D SrcSampler;

layout(location = 0) out vec4 fragColor;

const ivec3 SIG[4] = ivec3[4](
    ivec3(197, 197, 44), ivec3(109, 176, 21), ivec3(208, 109, 142), ivec3(65, 65, 65)
);
const ivec3 NIB[16] = ivec3[16](
    ivec3(247, 233, 163), ivec3(199, 199, 199), ivec3(255, 0, 0), ivec3(160, 160, 255),
    ivec3(167, 167, 167), ivec3(0, 124, 0), ivec3(255, 255, 255), ivec3(164, 168, 184),
    ivec3(151, 109, 77), ivec3(112, 112, 112), ivec3(64, 64, 255), ivec3(143, 119, 72),
    ivec3(255, 252, 245), ivec3(216, 127, 51), ivec3(178, 76, 216), ivec3(102, 153, 216)
);

ivec3 rgbAt(int x, int y) {
    return ivec3(round(texelFetch(SrcSampler, ivec2(x, y), 0).rgb * 255.0));
}

int nibbleAt(int k) {
    ivec3 c = rgbAt(k & 127, k >> 7);
    for (int i = 0; i < 16; i++) {
        if (c == NIB[i]) {
            return i;
        }
    }
    return 0;
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    bool valid = true;
    for (int i = 0; i < 4; i++) {
        valid = valid && (rgbAt(i, 0) == SIG[i]);
    }
    int k = 4 + 4 * (p.y * 64 + p.x);
    int v = 0;
    if (valid && k + 3 < 128 * 128) {
        for (int n = 0; n < 4; n++) {
            v |= nibbleAt(k + n) << (4 * n);
        }
    }
    fragColor = vec4(float(v & 255) / 255.0, float(v >> 8) / 255.0, valid ? 1.0 : 0.0, 1.0);
}
