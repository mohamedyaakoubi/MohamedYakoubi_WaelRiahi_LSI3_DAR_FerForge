package tn.fss.ferforge.load;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Delays in milliseconds, summarised by the nearest-rank percentile (N1), as the judge bot does. */
final class Stats {

    private final List<Double> sorted;

    private Stats(List<Double> sorted) {
        this.sorted = sorted;
    }

    static Stats of(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return new Stats(sorted);
    }

    int count() {
        return sorted.size();
    }

    /** The smallest value with at least p percent of the values at or below it. */
    double percentile(double p) {
        if (sorted.isEmpty()) {
            return Double.NaN;
        }
        int rank = (int) Math.ceil(p / 100.0 * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }

    String summary() {
        return sorted.isEmpty() ? "no values"
                : String.format(Locale.ROOT, "median %.1f, p95 %.1f, max %.1f (n=%d)", percentile(50), percentile(95),
                        percentile(100), count());
    }
}
