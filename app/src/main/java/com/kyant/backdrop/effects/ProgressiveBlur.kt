package com.kyant.backdrop.effects

import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.internal.RuntimeShaderEffect
import com.kyant.backdrop.internal.chain
import com.kyant.backdrop.isRuntimeShaderSupported

/**
 * A separable, gradient-driven Gaussian blur used behind the collapsing top app bar.
 *
 * The horizontal pass runs first, then the vertical pass. Each fragment derives its radius
 * from its Y position: full strength at the top, fading to zero at the bottom. This is a
 * compact two-pass version of the progressive-blur approach used by Miuix.
 *
 * Only call on API 33+; [BackdropEffectScope] also guards on [isRuntimeShaderSupported].
 *
 * @param radius maximum blur radius in pixels at the top edge.
 * @param curve falloff exponent; 0.6 matches the Miuix top bar gradient.
 */
fun BackdropEffectScope.progressiveBlur(
    radius: Float,
    curve: Float = 0.6f
) {
    if (!isRuntimeShaderSupported() || radius <= 0f) return
    val width = size.width
    val height = size.height
    if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return

    val horizontal = obtainRuntimeShader(
        "ProgressiveBlurHorizontal",
        ProgressiveBlurHorizontalShader
    ).apply {
        setFloatUniform("size", width, height)
        setFloatUniform("maxRadius", radius)
        setFloatUniform("curve", curve)
    }
    val vertical = obtainRuntimeShader(
        "ProgressiveBlurVertical",
        ProgressiveBlurVerticalShader
    ).apply {
        setFloatUniform("size", width, height)
        setFloatUniform("maxRadius", radius)
        setFloatUniform("curve", curve)
    }

    renderEffect = renderEffect
        .chain(RuntimeShaderEffect(horizontal, "content"))
        .chain(RuntimeShaderEffect(vertical, "content"))
}

private fun progressiveBlurShader(horizontal: Boolean): String {
    val delta = if (horizontal) "float2(offset, 0.0)" else "float2(0.0, offset)"
    return """
uniform shader content;
uniform float2 size;
uniform float maxRadius;
uniform float curve;

half4 main(float2 xy) {
    float raw = clamp(xy.y / max(size.y, 1.0), 0.0, 1.0);
    float radius = maxRadius * (1.0 - pow(raw, curve));
    if (radius <= 0.5) {
        return content.eval(xy);
    }
    float step = radius * 0.125;
    float2 hi = size - float2(0.5);
    half4 sum = content.eval(xy);
    float weightSum = 1.0;
    for (int i = 1; i <= 8; i++) {
        float offset = step * float(i);
        float x = float(i) * 0.125;
        float weight = exp(-2.0 * x * x);
        float2 delta = $delta;
        float2 p1 = clamp(xy + delta, float2(0.5), hi);
        float2 p2 = clamp(xy - delta, float2(0.5), hi);
        half w = half(weight);
        sum += (content.eval(p1) + content.eval(p2)) * w;
        weightSum += 2.0 * weight;
    }
    return sum / half(weightSum);
}
"""
}

private val ProgressiveBlurHorizontalShader = progressiveBlurShader(horizontal = true)
private val ProgressiveBlurVerticalShader = progressiveBlurShader(horizontal = false)
