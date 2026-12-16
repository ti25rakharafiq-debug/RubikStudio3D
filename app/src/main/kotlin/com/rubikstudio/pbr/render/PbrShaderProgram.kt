package com.rubikstudio.pbr.render

import android.opengl.GLES30
import android.util.Log

/** Parameter material per finish (dipetakan dari nama FinishMaterial). */
class FinishParams(
    val bodyColor: FloatArray,
    val metallic: Float,
    val roughness: Float,
    val bodyMetallic: Float,
    val bodyRoughness: Float,
    val clearcoat: Float,
    val glassAlpha: Float,
    val rimBoost: Float,
    val anisotropy: Float,
    val grain: Float,
    val goldTint: Float,
    val isGlass: Boolean
) {
    companion object {
        val PLASTIC = FinishParams(floatArrayOf(0.012f, 0.012f, 0.014f), 0f, 0.38f, 0f, 0.5f, 0.35f, 1f, 0.15f, 0f, 0.05f, 0f, false)
        val CRYSTAL_GLASS = FinishParams(floatArrayOf(0.02f, 0.03f, 0.04f), 0f, 0.05f, 0f, 0.12f, 1f, 0.52f, 1.0f, 0f, 0f, 0f, true)
        val MIRROR_TITANIUM = FinishParams(floatArrayOf(0.05f, 0.055f, 0.06f), 1f, 0.14f, 0.8f, 0.35f, 0.15f, 1f, 0.3f, 0.85f, 0.55f, 0f, false)
        val CARBON_GOLD = FinishParams(floatArrayOf(0.02f, 0.02f, 0.022f), 0.92f, 0.26f, 0.4f, 0.4f, 0.45f, 1f, 0.35f, 0.65f, 0.4f, 0.35f, false)

        private val cache = HashMap<String, FinishParams>()

        fun fromName(name: String): FinishParams = cache.getOrPut(name) {
            val n = name.uppercase()
            when {
                n.contains("GLASS") || n.contains("CRYSTAL") -> CRYSTAL_GLASS
                n.contains("TITANIUM") || n.contains("MIRROR") -> MIRROR_TITANIUM
                n.contains("CARBON") || n.contains("GOLD") -> CARBON_GOLD
                else -> PLASTIC
            }
        }
    }
}

/**
 * Program shader PBR (#version 300 es). Satu program, 4 mode (uniform uMode):
 * 0 = mesh, 1 = latar radial, 2 = lantai, 3 = refleksi lantai.
 */
class PbrShaderProgram {
    val programId: Int
    private val locations = HashMap<String, Int>()

    init {
        val vs = compile(GLES30.GL_VERTEX_SHADER, VERTEX_SRC)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SRC)
        val p = GLES30.glCreateProgram()
        if (p == 0) throw IllegalStateException("glCreateProgram gagal")
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val status = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            GLES30.glDeleteProgram(p)
            throw IllegalStateException("Link program PBR gagal: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        programId = p
        GLES30.glValidateProgram(p)
        val vstat = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_VALIDATE_STATUS, vstat, 0)
        if (vstat[0] == 0) Log.w(TAG, "Validasi program: ${GLES30.glGetProgramInfoLog(p)}")
    }

    private fun compile(type: Int, src: String): Int {
        val sh = GLES30.glCreateShader(type)
        if (sh == 0) throw IllegalStateException("glCreateShader gagal")
        GLES30.glShaderSource(sh, src)
        GLES30.glCompileShader(sh)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(sh)
            GLES30.glDeleteShader(sh)
            val kind = if (type == GLES30.GL_VERTEX_SHADER) "Vertex" else "Fragment"
            throw IllegalStateException("Compile $kind shader gagal: $log")
        }
        return sh
    }

    fun use() = GLES30.glUseProgram(programId)

    fun delete() = GLES30.glDeleteProgram(programId)

    private fun loc(name: String): Int = locations.getOrPut(name) { GLES30.glGetUniformLocation(programId, name) }

    fun setInt(name: String, v: Int) = GLES30.glUniform1i(loc(name), v)
    fun setFloat(name: String, v: Float) = GLES30.glUniform1f(loc(name), v)
    fun setVec3(name: String, x: Float, y: Float, z: Float) = GLES30.glUniform3f(loc(name), x, y, z)
    fun setMat4(name: String, m: FloatArray) = GLES30.glUniformMatrix4fv(loc(name), 1, false, m, 0)
    fun setVec4Array(name: String, data: FloatArray) = GLES30.glUniform4fv(loc(name), data.size / 4, data, 0)

    fun applyFinish(p: FinishParams) {
        setVec3("uBodyColor", p.bodyColor[0], p.bodyColor[1], p.bodyColor[2])
        setFloat("uMetallic", p.metallic)
        setFloat("uRoughness", maxOf(p.roughness, 0.24f))
        setFloat("uBodyMetallic", p.bodyMetallic)
        setFloat("uBodyRoughness", p.bodyRoughness)
        setFloat("uClearcoat", minOf(p.clearcoat, 0.45f))
        setFloat("uGlassAlpha", p.glassAlpha)
        setFloat("uRimBoost", minOf(p.rimBoost, 0.35f))
        setFloat("uAnisotropy", p.anisotropy)
        setFloat("uGrain", p.grain)
        setFloat("uGoldTint", p.goldTint)
        setInt("uIsGlass", if (p.isGlass) 1 else 0)
    }

    companion object {
        private const val TAG = "PbrShaderProgram"

        private val VERTEX_SRC = """
#version 300 es
precision highp float;
precision highp int;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
layout(location = 3) in float aSlot;
layout(location = 4) in float aAo;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform int uMode;
uniform float uFloorY;
uniform float uFloorR;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;
flat out float vSlot;
out float vAo;
out vec2 vScreen;

void main() {
    vWorldPos = vec3(0.0);
    vNormal = vec3(0.0, 1.0, 0.0);
    vUv = vec2(0.0);
    vSlot = 0.0;
    vAo = 1.0;
    vScreen = vec2(0.0);

    if (uMode == 1) {
        vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
        vScreen = p * 2.0 - 1.0;
        gl_Position = vec4(vScreen, 0.9999, 1.0);
        return;
    }
    if (uMode == 2) {
        float x = float(gl_VertexID & 1) * 2.0 - 1.0;
        float z = float((gl_VertexID >> 1) & 1) * 2.0 - 1.0;
        vec3 wp = vec3(x * uFloorR, uFloorY, z * uFloorR);
        vWorldPos = wp;
        gl_Position = uViewProj * vec4(wp, 1.0);
        return;
    }
    vec4 wp = uModel * vec4(aPos, 1.0);
    vWorldPos = wp.xyz;
    mat3 nm = transpose(inverse(mat3(uModel)));
    vNormal = normalize(nm * aNormal);
    vUv = aUv;
    vSlot = aSlot;
    vAo = aAo;
    gl_Position = uViewProj * wp;
}
""".trimIndent()

        private val FRAGMENT_SRC = """
#version 300 es
precision highp float;
precision highp int;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;
flat in float vSlot;
in float vAo;
in vec2 vScreen;

out vec4 fragColor;

uniform int uMode;
uniform vec3 uCamPos;
uniform float uAspect;
uniform vec4 uFaceColors[12];
uniform vec3 uBodyColor;
uniform float uMetallic;
uniform float uRoughness;
uniform float uBodyMetallic;
uniform float uBodyRoughness;
uniform float uClearcoat;
uniform float uGlassAlpha;
uniform float uRimBoost;
uniform float uAnisotropy;
uniform float uGrain;
uniform float uGoldTint;
uniform int uIsGlass;
uniform float uFloorY;
uniform float uFloorR;
uniform float uFloorFade;

const float PI = 3.14159265359;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

// softbox persegi pada ruang arah
float rectLight(vec3 d, vec3 c, vec3 up, float w, float h, float soft) {
    vec3 cn = normalize(c);
    float f = dot(d, cn);
    if (f <= 0.02) return 0.0;
    vec3 r = normalize(cross(up, cn));
    vec3 u = cross(cn, r);
    vec2 p = vec2(dot(d, r), dot(d, u)) / f;
    vec2 q = abs(p) - vec2(w, h);
    float dist = max(q.x, q.y);
    return 1.0 - smoothstep(-soft, soft, dist);
}

// Lingkungan studio prosedural: 3 softbox + garis horizon tajam + lantai gelap
vec3 studioEnv(vec3 d, float rough) {
    float soft = 0.03 + rough * rough * 1.1;
    float y = d.y;
    vec3 col = mix(vec3(0.020, 0.024, 0.031), vec3(0.085, 0.100, 0.122), smoothstep(-0.15, 0.95, y));
    col = mix(col, vec3(0.010, 0.012, 0.016), 1.0 - smoothstep(-0.45, 0.0, y));
    float hw = 0.010 + rough * 0.22;
    float hl = exp(-(y * y) / (hw * hw));
    col += vec3(0.55, 0.62, 0.72) * hl * 0.85 * (1.0 - 0.6 * rough);
    col += vec3(1.00, 0.98, 0.95) * 2.4 * rectLight(d, vec3(0.0, 1.0, 0.25), vec3(0.0, 0.0, 1.0), 0.85, 0.55, soft);
    col += vec3(1.00, 0.94, 0.86) * 1.5 * rectLight(d, vec3(-1.0, 0.45, 0.35), vec3(0.0, 1.0, 0.0), 0.33, 0.85, soft);
    col += vec3(0.82, 0.90, 1.00) * 1.2 * rectLight(d, vec3(1.0, 0.30, -0.30), vec3(0.0, 1.0, 0.0), 0.26, 0.80, soft);
    return col;
}

vec3 irradiance(vec3 n) {
    vec3 amb = mix(vec3(0.030, 0.035, 0.045), vec3(0.17, 0.19, 0.23), n.y * 0.5 + 0.5);
    amb += vec3(1.00, 0.98, 0.95) * 0.55 * max(n.y, 0.0);
    amb += vec3(1.00, 0.94, 0.86) * 0.30 * max(dot(n, normalize(vec3(-1.0, 0.45, 0.35))), 0.0);
    amb += vec3(0.82, 0.90, 1.00) * 0.24 * max(dot(n, normalize(vec3(1.0, 0.30, -0.30))), 0.0);
    return amb;
}

// Cook-Torrance: GGX NDF, Schlick-GGX geometri (Smith), Fresnel-Schlick
float D_GGX(float NoH, float a) {
    float a2 = a * a;
    float d = NoH * NoH * (a2 - 1.0) + 1.0;
    return a2 / (PI * d * d + 1e-5);
}
float G_SchlickGGX(float NoX, float k) {
    return NoX / (NoX * (1.0 - k) + k);
}
float G_Smith(float NoV, float NoL, float rough) {
    float r = rough + 1.0;
    float k = r * r / 8.0;
    return G_SchlickGGX(NoV, k) * G_SchlickGGX(NoL, k);
}
vec3 F_Schlick(float c, vec3 F0) {
    return F0 + (1.0 - F0) * pow(1.0 - c, 5.0);
}

vec2 envBRDFApprox(float roughness, float NoV) {
    const vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
    const vec4 c1 = vec4(1.0, 0.0425, 1.04, -0.04);
    vec4 r = roughness * c0 + c1;
    float a004 = min(r.x * r.x, exp2(-9.28 * NoV)) * r.x + r.y;
    return vec2(-1.04, 1.04) * a004 + r.zw;
}

void directLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float metal,
                 float rough, vec3 F0, inout vec3 diff, inout vec3 spec) {
    vec3 H = normalize(V + L);
    float NoL = max(dot(N, L), 0.0);
    float NoV = max(dot(N, V), 1e-3);
    float NoH = max(dot(N, H), 0.0);
    float VoH = max(dot(V, H), 0.0);
    float a = max(rough * rough, 0.002);
    float D = D_GGX(NoH, a);
    float G = G_Smith(NoV, NoL, rough);
    vec3 F = F_Schlick(VoH, F0);
    vec3 sp = D * G * F / (4.0 * NoV * NoL + 1e-3);
    vec3 kd = (1.0 - F) * (1.0 - metal);
    diff += kd * albedo / PI * radiance * NoL;
    spec += sp * radiance * NoL;
}

float coatDirect(vec3 N, vec3 V, vec3 L) {
    vec3 H = normalize(V + L);
    float NoL = max(dot(N, L), 0.0);
    float NoV = max(dot(N, V), 1e-3);
    float NoH = max(dot(N, H), 0.0);
    float VoH = max(dot(V, H), 0.0);
    float a = 0.0036;
    float D = D_GGX(NoH, a);
    float G = G_Smith(NoV, NoL, 0.06);
    float F = 0.04 + 0.96 * pow(1.0 - VoH, 5.0);
    return D * G * F / (4.0 * NoV * NoL + 1e-3) * NoL;
}

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

vec3 toDisplay(vec3 c) {
    // tone map pada kanal puncak agar hue & saturasi stiker terjaga
    float peak = max(max(c.r, c.g), max(c.b, 1e-5));
    vec3 keep = c * (aces(vec3(peak)).r / peak);
    return pow(mix(aces(c), keep, 0.75), vec3(1.0 / 2.2));
}

void main() {
    if (uMode == 1) {
        vec2 p = vec2(vScreen.x * uAspect, vScreen.y);
        float r = length(p * vec2(0.85, 1.0));
        vec3 c = mix(vec3(0.125, 0.145, 0.178), vec3(0.020, 0.024, 0.032), smoothstep(0.0, 1.45, r));
        c += (hash21(gl_FragCoord.xy) - 0.5) / 255.0;
        fragColor = vec4(c, 1.0);
        return;
    }
    if (uMode == 2) {
        float r = length(vWorldPos.xz) / uFloorR;
        float edge = 1.0 - smoothstep(0.25, 1.0, r);
        float spot = 1.0 - smoothstep(0.0, 0.55, r);
        vec3 c = vec3(0.045, 0.052, 0.066) + vec3(0.050, 0.058, 0.074) * spot;
        c *= 0.55 + 0.45 * smoothstep(0.0, 0.32, r);
        float a = edge * 0.92 * uFloorFade;
        fragColor = vec4(c * a, a);
        return;
    }

    vec3 N = normalize(vNormal);
    vec3 V = normalize(uCamPos - vWorldPos);
    float slot = vSlot;

    vec3 albedo = uBodyColor;
    float metal = uBodyMetallic;
    float rough = uBodyRoughness;
    bool isFace = false;

    if (slot > -0.5) {
        int idx = clamp(int(slot + 0.5), 0, 11);
        vec4 fc = uFaceColors[idx];
        if (fc.a > 0.5) {
            isFace = true;
            albedo = pow(fc.rgb, vec3(2.2));
            albedo = mix(albedo, albedo * vec3(1.0, 0.78, 0.40) * 1.35, uGoldTint);
            metal = uMetallic;
            rough = uRoughness;
        }
    } else if (slot > -2.5) {
        albedo = vec3(0.012); metal = 0.0; rough = 0.78;
    } else if (slot > -3.5) {
        albedo = vec3(1.00, 0.77, 0.34); metal = 1.0; rough = 0.22;
    } else {
        albedo = vec3(0.95, 0.96, 0.98); metal = 1.0; rough = 0.07;
    }

    bool shell = slot > -1.5;

    // Micro-grain + anisotropic brushed streak
    vec3 Nb = N;
    if (shell && (uAnisotropy > 0.001 || uGrain > 0.001)) {
        vec3 dp1 = dFdx(vWorldPos);
        vec3 dp2 = dFdy(vWorldPos);
        vec2 du1 = dFdx(vUv);
        vec2 du2 = dFdy(vUv);
        vec3 T = dp1 * du2.y - dp2 * du1.y;
        float tl = length(T);
        T = tl > 1e-8 ? T / tl : normalize(cross(N, vec3(0.0, 1.0, 0.001)));
        T = normalize(T - N * dot(N, T));
        vec3 B = cross(N, T);
        float streak = vnoise(vec2(vUv.y * 220.0, vUv.x * 3.0)) * 0.65
                     + vnoise(vec2(vUv.y * 620.0, vUv.x * 5.0)) * 0.35;
        float g = hash21(vUv * 900.0);
        vec3 jitter = vec3(hash21(vUv * 700.0), hash21(vUv * 700.0 + 7.1), hash21(vUv * 700.0 + 13.7)) - 0.5;
        Nb = normalize(N + B * (streak - 0.5) * 0.18 * uAnisotropy + jitter * 0.05 * uGrain);
        rough = clamp(rough + (streak - 0.5) * 0.12 * uAnisotropy + (g - 0.5) * 0.06 * uGrain, 0.04, 1.0);
    }

    float NoV = max(dot(Nb, V), 1e-3);
    float NoVg = max(dot(N, V), 1e-3);
    vec3 F0 = mix(vec3(0.04), albedo, metal);
    vec3 R = reflect(-V, Nb);

    vec2 ab = envBRDFApprox(rough, NoV);
    vec3 specIBL = studioEnv(R, rough) * (F0 * ab.x + ab.y);
    vec3 diffIBL = irradiance(Nb) * albedo * (1.0 - metal);
    float ao = vAo;
    float specOcc = clamp(pow(NoV + ao, exp2(-16.0 * rough - 1.0)) - 1.0 + ao, 0.0, 1.0);

    vec3 diff = diffIBL * ao;
    vec3 spec = specIBL * specOcc;

    vec3 L0 = normalize(vec3(0.0, 1.0, 0.25));
    vec3 L1 = normalize(vec3(-1.0, 0.45, 0.35));
    vec3 L2 = normalize(vec3(1.0, 0.30, -0.30));
    vec3 R0 = vec3(1.00, 0.98, 0.95) * 2.2;
    vec3 R1 = vec3(1.00, 0.94, 0.86) * 1.6;
    vec3 R2 = vec3(0.82, 0.90, 1.00) * 1.3;
    vec3 dDiff = vec3(0.0);
    vec3 dSpec = vec3(0.0);
    directLight(Nb, V, L0, R0, albedo, metal, rough, F0, dDiff, dSpec);
    directLight(Nb, V, L1, R1, albedo, metal, rough, F0, dDiff, dSpec);
    directLight(Nb, V, L2, R2, albedo, metal, rough, F0, dDiff, dSpec);
    diff += dDiff * ao;
    spec += dSpec * specOcc;

    // Clearcoat
    if (shell && uClearcoat > 0.001) {
        vec3 Rc = reflect(-V, N);
        float Fc = 0.04 + 0.96 * pow(1.0 - NoVg, 5.0);
        vec3 cc = studioEnv(Rc, 0.04) * Fc * uClearcoat;
        float cd = coatDirect(N, V, L0) * 2.2 + coatDirect(N, V, L1) * 1.6 + coatDirect(N, V, L2) * 1.3;
        float att = 1.0 - Fc * uClearcoat;
        diff *= att;
        spec = spec * att + cc + vec3(cd) * uClearcoat * 0.35;
    }

    vec3 outRgb;
    float outA = 1.0;
    if (uIsGlass == 1 && shell) {
        float fres = pow(1.0 - NoVg, 4.0);
        outA = isFace ? mix(uGlassAlpha, 1.0, fres * 0.6) : clamp(uGlassAlpha + 0.28, 0.0, 1.0);
        vec3 rim = mix(vec3(0.55, 0.75, 1.00), albedo * 2.0 + 0.4, 0.35) * fres * uRimBoost * 0.9;
        outRgb = toDisplay(diff) * outA + toDisplay(spec + rim);
    } else {
        outRgb = toDisplay(diff + spec);
    }

    if (uMode == 3) {
        float d = max(uFloorY - vWorldPos.y, 0.0);
        float r = length(vWorldPos.xz) / uFloorR;
        float f = exp(-d * 0.9) * (1.0 - smoothstep(0.3, 0.95, r)) * 0.38 * uFloorFade;
        fragColor = vec4(outRgb * f, outA * f);
        return;
    }
    fragColor = vec4(outRgb, outA);
}
""".trimIndent()
    }
}
