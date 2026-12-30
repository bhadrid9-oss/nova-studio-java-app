package app.novastudio.models;

import java.util.Locale;

/**
 * Decides whether a model fits in RAM. The policy is deliberately conservative:
 * keep the OS and the next model swap alive, and treat anything above ~70% of
 * usable free memory as "tight".
 */
public final class FitCalculator {
    public static final double COMFORT_RATIO = 0.70;

    public record FitResult(FitLevel level, long modelRamMb, long usableRamMb, double ratio) {
        public String message() {
            return String.format(Locale.ROOT, "%s · needs ~%d MB of ~%d MB usable (%.0f%%)",
                    level.label(), modelRamMb, usableRamMb, ratio * 100);
        }
    }

    private FitCalculator() {}

    public static long usableRamMb(HardwareInfo hw) {
        long reserve = Math.max(512, Math.round(hw.totalRamMb() * 0.12));
        long byTotal = Math.max(384, hw.totalRamMb() - reserve);
        return Math.max(384, Math.min(hw.availableRamMb(), byTotal));
    }

    public static FitResult evaluate(long modelRamMb, HardwareInfo hw) {
        long usable = usableRamMb(hw);
        double ratio = modelRamMb / (double) usable;
        FitLevel level = ratio <= COMFORT_RATIO ? FitLevel.FITS
                : ratio <= 1.0 ? FitLevel.TIGHT
                : FitLevel.TOO_BIG;
        return new FitResult(level, modelRamMb, usable, ratio);
    }

    public static FitResult evaluate(CatalogModel model, HardwareInfo hw) {
        return evaluate(model.effectiveRamMb(), hw);
    }

    public static FitResult evaluate(ModelInfo model, HardwareInfo hw) {
        return evaluate(model.estimatedRamMb(), hw);
    }

    /**
     * Rough CPU-only tokens/sec estimate for Q4-class models, calibrated for a
     * 2015 4-core i5 (about 4 t/s for 3B, 20 t/s for 1B). GPU provides a small
     * bonus only when enough VRAM is reported.
     */
    public static double estimateTokensPerSecond(double paramsB, HardwareInfo hw) {
        double p = Math.max(0.15, paramsB);
        double base = 26.0 / Math.pow(p, 1.05) * (Math.max(1, hw.cores()) / 4.0);
        if (hw.hasGpu() && hw.gpuVramMb() >= 2048) base *= 1.15;
        return Math.round(Math.max(1.5, Math.min(60.0, base)) * 10.0) / 10.0;
    }
}
