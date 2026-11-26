package tn.fss.ferforge.bot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Measured delays in milliseconds, summarised by the nearest-rank percentile (N1). */
final class Delays {

    private final List<Double> values = new ArrayList<>();

    void add(double millis) {
        values.add(millis);
    }

    int count() {
        return values.size();
    }

    /** Nearest-rank method: the smallest value with at least p percent of the values at or below it. */
    double percentile(double p) {
        if (values.isEmpty()) {
            return Double.NaN;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }

    String summary() {
        return count() == 0 ? "no values"
                : String.format(java.util.Locale.ROOT, "median %.1f, p95 %.1f, max %.1f (n=%d)",
                        percentile(50), percentile(95), percentile(100), count());
    }
}
