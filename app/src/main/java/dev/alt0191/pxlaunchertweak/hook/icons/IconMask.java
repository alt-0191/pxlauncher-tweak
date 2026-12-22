package dev.alt0191.pxlaunchertweak.hook.icons;

import static java.lang.Math.*;

import dev.alt0191.pxlaunchertweak.prefs.Algorithm;

final class IconMask {
    final byte[] alpha;
    final byte[] inverted;
    final float scale;

    private IconMask(byte[] alpha, float scale) {
        this.alpha = alpha;
        this.inverted = alpha;
        this.scale = scale;
    }

    private IconMask(byte[] alpha, byte[] inverted, float scale) {
        this.alpha = alpha;
        this.inverted = inverted;
        this.scale = scale;
    }

    private static int red(int color) {
        return (color >> 16) & 255;
    }

    private static int green(int color) {
        return (color >> 8) & 255;
    }

    private static int blue(int color) {
        return color & 255;
    }

    private static int brightest(int color) {
        return max(red(color), max(green(color), blue(color)));
    }

    private static int darkest(int color) {
        return min(red(color), min(green(color), blue(color)));
    }

    private static double limit(double value) {
        return max(0, min(1, value));
    }

    // A stable color near the circular edge is a better background cue than brightness.
    private static int background(int n, int[] pixels) {
        int[] bins = new int[4096];
        int samples = 0;
        int winner = 0;
        int step = max(1, n / 96);
        for (int y = step / 2; y < n; y += step) {
            for (int x = step / 2; x < n; x += step) {
                int dx = 2 * x + 1 - n;
                int dy = 2 * y + 1 - n;
                int distance = dx * dx + dy * dy;
                if (distance < n * n * .64 || distance > n * n * .92) continue;
                int color = pixels[y * n + x];
                if ((color >>> 24) < 200) continue;
                samples++;
                int key =
                        (red(color) >> 4) * 256 + (green(color) >> 4) * 16 + (blue(color) >> 4);
                if (++bins[key] > bins[winner]) winner = key;
            }
        }
        if (samples == 0 || bins[winner] * 5 < samples) return 0;
        int r = winner >> 8;
        int g = (winner >> 4) & 15;
        int b = winner & 15;
        int support = 0;
        for (int i = 0; i < bins.length; i++) {
            if (bins[i] == 0) continue;
            if (abs((i >> 8) - r) <= 2 &&
                    abs(((i >> 4) & 15) - g) <= 2 &&
                    abs((i & 15) - b) <= 2) {
                support += bins[i];
            }
        }
        if (support * 2 < samples) return 0;
        return 0xff080808 | (r << 20) | (g << 12) | (b << 4);
    }

    // Preserve white cutouts within dark shapes on a colored background.
    private static boolean hasDarkMark(int[] pixels, int base) {
        if (brightest(base) < 96) return false;
        int count = 0;
        for (int color : pixels) {
            if ((color >>> 24) > 192 && brightest(color) < 45) count++;
            if (count > pixels.length / 50) return true;
        }
        return false;
    }

    private static int level(int color, int base, int colorWeight, boolean darkMark) {
        int r = red(color);
        int g = green(color);
        int b = blue(color);
        if (base != 0) {
            r = abs(r - red(base));
            g = abs(g - green(base));
            b = abs(b - blue(base));
            double distance =
                    (29 * r + 49 * g + 22 * b + colorWeight * max(r, max(g, b)))
                            / (double) (100 + colorWeight);
            if (darkMark) distance *= limit((255 - darkest(color)) / 150.);
            return (int) round(distance);
        }
        int chroma = brightest(color) - darkest(color);
        return 255 - (29 * r + 49 * g + 22 * b - 11 * chroma) / 100;
    }

    private static int percentile(int[] histogram, int count) {
        for (int i = 0; i < 256; i++) {
            if ((count -= histogram[i]) <= 0) return i;
        }
        return 255;
    }

    private static double mean(int[] sums, int n, int x, int y, int radius) {
        int left = max(0, x - radius);
        int top = max(0, y - radius);
        int right = min(n, x + radius + 1);
        int bottom = min(n, y + radius + 1);
        return (sums[bottom * (n + 1) + right]
                        - sums[bottom * (n + 1) + left]
                        - sums[top * (n + 1) + right]
                        + sums[top * (n + 1) + left])
                / (double) ((right - left) * (bottom - top));
    }

    // Fit isolated marks. Ignore the outermost 0.5% of ink when estimating radius.
    private static float fit(int n, int ink, int edge, int[] radii) {
        if (radii == null || edge * 100 > ink) return 1f;
        int radius = percentile(radii, ink - ink / 200);
        double byRadius = .80 * 255 / max(1, radius);
        double byArea = sqrt(.23 * n * n / ink);
        double fitted = min(byArea, byRadius);
        return fitted > .97 ? 1f : (float) fitted;
    }

    static IconMask create(int n, int[] pixels, Algorithm algorithm) {
        int base = background(n, pixels);
        int colorWeight = brightest(base) - darkest(base) > 72 ? 155 : 25;
        boolean darkMark = hasDarkMark(pixels, base);
        byte[] mask = new byte[n * n];
        int[] histogram = new int[256];
        int[] sums = algorithm == Algorithm.TONAL ? null : new int[(n + 1) * (n + 1)];
        int count = 0;
        for (int y = 0; y < n; y++) {
            int row = 0;
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                int color = pixels[i];
                int value = level(color, base, colorWeight, darkMark);
                mask[i] = (byte) value;
                if ((color >>> 24) > 178) {
                    histogram[value]++;
                    count++;
                }
                if (sums != null) {
                    row += value;
                    sums[(y + 1) * (n + 1) + x + 1] =
                            sums[y * (n + 1) + x + 1] + row;
                }
            }
        }
        if (count < n * n / 100) return null;
        int low = percentile(histogram, max(count * 3 / 100, 1));
        int high = percentile(histogram, max(count * 97 / 100, 1));
        boolean silhouette =
                high - low < 16 && count < n * n * 9 / 10 && histogram[high] > count / 2;
        double range = max(90, high - low);
        int inner = max(2, n / 104);
        int outer = max(4, n / 27);
        int[] radii = base != 0 || silhouette ? new int[256] : null;
        int ink = 0;
        int edge = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                int value = mask[i] & 255;
                double opacity = (pixels[i] >>> 24) / 255.;
                double tone = silhouette ? 1 : limit((value - low) / range);
                // Measure the source before applying any contrast curve.
                double weight = tone * opacity;
                if (weight > .36) ink++;
                if (radii != null && weight > .08) {
                    int dx = 2 * x + 1 - n;
                    int dy = 2 * y + 1 - n;
                    if (max(abs(dx), abs(dy)) >= .96 * n) edge++;
                    if (weight > .36) {
                        int radius = (int) round(sqrt(dx * dx + dy * dy) * 255 / n);
                        radii[min(radius, 255)]++;
                    }
                }
                double output;
                if (algorithm == Algorithm.TONAL || silhouette) {
                    output = tone * .92;
                } else {
                    double near = mean(sums, n, x, y, inner);
                    double broad = mean(sums, n, x, y, outer);
                    double detail = ((value - near) * .65 + (near - broad) * .45) / range;
                    double clean = base == 0 ? tone : limit((tone - .17) / .75);
                    output = limit(clean + detail);
                    if (algorithm == Algorithm.HIGH_CONTRAST) {
                        double softened = limit((clean - .5) * 1.55 + .5 + detail);
                        output =
                                .23 * output
                                        + .77 * softened * softened * (3 - 2 * softened);
                    }
                }
                mask[i] = (byte) round(255 * output * opacity);
            }
        }
        if (ink < n * n / 100 || ink > n * n * 94 / 100) return null;
        return new IconMask(mask, fit(n, ink, edge, radii));
    }

    // Complement premultiplied coverage inside the source alpha.
    static IconMask createInverted(int n, int[] pixels, Algorithm algorithm) {
        IconMask base = create(n, pixels, algorithm);
        if (base == null) return null;
        byte[] inverted = new byte[n * n];
        for (int i = 0; i < inverted.length; i++) {
            int sourceAlpha = pixels[i] >>> 24;
            inverted[i] = (byte) max(0, min(255, sourceAlpha - (base.alpha[i] & 255)));
        }
        return new IconMask(base.alpha, inverted, base.scale);
    }
}
