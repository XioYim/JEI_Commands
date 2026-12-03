package com.xioyim.jeicommands;

/**
 * 效果名着色：把 {@code MobEffect#getColor()} 处理成「浅灰底上能看清」的版本。
 *
 * <p>算法照抄 JEED 的 {@code HSLColor.getProcessedColor}（亮度下限 0.47、饱和度按色调做一点
 * 补偿后 ×0.81）。自己实现而不是调用它，是因为列表页要在没有 JEED 的情况下也能单独工作，
 * 而且 JEED 换包把类挪走时这里不会跟着炸。</p>
 */
final class EffectNameColor {

    private static final float MIN_LIGHTNESS = 0.47F;
    private static final float SATURATION_SCALE = 0.81F;
    private static final float SATURATION_DIP = 0.15F;
    private static final float DIP_ANGLE = 90.0F;

    private EffectNameColor() {}

    static int of(int rgb) {
        float[] hsl = toHsl(rgb);
        float h = hsl[0];
        float s = hsl[1];
        float l = hsl[2];

        // 饱和度不能超过该亮度下色域允许的上限
        float chroma = 1.0F - Math.abs(2.0F * l - 1.0F);
        if (s > chroma) s = chroma;
        if (l < MIN_LIGHTNESS) l = MIN_LIGHTNESS;

        // 往偏蓝的色调压一点饱和度，避免紫/蓝效果名糊在灰底上
        double dip = (double) SATURATION_DIP * Math.exp(-DIP_ANGLE * Math.pow(h - 0.6666F, 2.0));
        s = Math.max(0.0F, s - (float) dip);
        s *= SATURATION_SCALE;

        return toRgb(h, s, l);
    }

    private static float[] toHsl(int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255.0F;
        float g = ((rgb >> 8) & 0xFF) / 255.0F;
        float b = (rgb & 0xFF) / 255.0F;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float l = (max + min) / 2.0F;
        if (max == min) return new float[]{0.0F, 0.0F, l};

        float d = max - min;
        float s = l > 0.5F ? d / (2.0F - max - min) : d / (max + min);
        float h;
        if (max == r) {
            h = (g - b) / d + (g < b ? 6.0F : 0.0F);
        } else if (max == g) {
            h = (b - r) / d + 2.0F;
        } else {
            h = (r - g) / d + 4.0F;
        }
        return new float[]{h / 6.0F, s, l};
    }

    private static int toRgb(float h, float s, float l) {
        float r;
        float g;
        float b;
        if (s == 0.0F) {
            r = g = b = l;
        } else {
            float q = l < 0.5F ? l * (1.0F + s) : l + s - l * s;
            float p = 2.0F * l - q;
            r = hue(p, q, h + 0.33333334F);
            g = hue(p, q, h);
            b = hue(p, q, h - 0.33333334F);
        }
        int ri = Math.round(clamp(r) * 255.0F);
        int gi = Math.round(clamp(g) * 255.0F);
        int bi = Math.round(clamp(b) * 255.0F);
        return (ri << 16) | (gi << 8) | bi;
    }

    private static float hue(float p, float q, float t) {
        if (t < 0.0F) t += 1.0F;
        if (t > 1.0F) t -= 1.0F;
        if (t < 0.16666667F) return p + (q - p) * 6.0F * t;
        if (t < 0.5F) return q;
        if (t < 0.6666667F) return p + (q - p) * (0.6666667F - t) * 6.0F;
        return p;
    }

    private static float clamp(float v) {
        return v < 0.0F ? 0.0F : (v > 1.0F ? 1.0F : v);
    }
}
