package w.core.diagnostic;

import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/**
 * Aggregates one monitor window. Memory is fixed: calls are counted in log-linear buckets, never stored.
 * Only calls that both enter and exit inside the window are counted.
 */
public final class MonitorStats {
    /** Returned by {@link #enter(long)} when the call must not be measured. */
    public static final long NOT_RECORDED = Long.MIN_VALUE;

    // 32 buckets per power of two: a bucket is at most 1/32 of its value wide, so its midpoint is within 1.6%.
    private static final int SUB_BITS = 5;
    private static final int SUB_COUNT = 1 << SUB_BITS;
    // 2^42 ns is about 73 minutes, above the longest allowed window.
    private static final int MAX_BITS = 42;
    private static final int BUCKET_COUNT = (MAX_BITS - SUB_BITS + 1) * SUB_COUNT;

    private final String id;
    private final String methodSignature;
    private final long windowNanos;

    private final LongAdder entered = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder totalNanos = new LongAdder();
    private final LongAccumulator min = new LongAccumulator(Math::min, Long.MAX_VALUE);
    private final LongAccumulator max = new LongAccumulator(Math::max, 0);
    private final LongAdder[] buckets = new LongAdder[BUCKET_COUNT];

    private final AtomicBoolean finished = new AtomicBoolean();
    private long startNanos;
    // Volatile write publishes startNanos to application threads.
    private volatile boolean started;

    public MonitorStats(String id, String methodSignature, int durationSeconds) {
        this.id = id;
        this.methodSignature = methodSignature;
        this.windowNanos = TimeUnit.SECONDS.toNanos(durationSeconds);
        for (int i = 0; i < buckets.length; i++) {
            buckets[i] = new LongAdder();
        }
    }

    public String getId() {
        return id;
    }

    public void start(long now) {
        startNanos = now;
        started = true;
    }

    public long enter(long now) {
        if (!started || now - startNanos >= windowNanos) {
            return NOT_RECORDED;
        }
        entered.increment();
        return now;
    }

    public void exit(long callStart, long now, boolean error) {
        if (callStart == NOT_RECORDED || now - startNanos > windowNanos) {
            return;
        }
        long cost = Math.max(0, now - callStart);
        if (error) {
            failed.increment();
        }
        totalNanos.add(cost);
        min.accumulate(cost);
        max.accumulate(cost);
        buckets[bucketIndex(cost)].increment();
    }

    /**
     * @return the summary for the first caller after the window started, null otherwise
     */
    public String finish(long now) {
        if (!started || !finished.compareAndSet(false, true)) {
            return null;
        }
        long elapsed = Math.min(now - startNanos, windowNanos);
        long[] counts = new long[buckets.length];
        long calls = 0;
        for (int i = 0; i < counts.length; i++) {
            counts[i] = buckets[i].sum();
            calls += counts[i];
        }
        long errors = Math.min(failed.sum(), calls);
        long unfinished = Math.max(0, entered.sum() - calls);
        double seconds = elapsed / 1e9;

        StringBuilder text = new StringBuilder("Monitor ").append(methodSignature)
                .append(format(", window: %.1fs", seconds))
                .append(elapsed < windowNanos ? " (stopped early)" : "")
                .append("\ncalls: ").append(calls)
                .append(", success: ").append(calls - errors)
                .append(", exception: ").append(errors)
                .append(format(" (%.2f%%)", calls == 0 ? 0 : errors * 100.0 / calls))
                .append(format(", qps: %.2f", seconds <= 0 ? 0 : calls / seconds))
                .append(", unfinished: ").append(unfinished);
        if (calls == 0) {
            return text.append("\ncost: no completed calls").toString();
        }
        return text.append("\ncost: min ").append(cost(min.get()))
                .append(", avg ").append(cost(totalNanos.sum() / calls))
                .append(", max ").append(cost(max.get()))
                .append("\nlatency percentile (approx, within 1.6%): p50 ").append(cost(percentile(counts, calls, 50)))
                .append(", p95 ").append(cost(percentile(counts, calls, 95)))
                .append(", p99 ").append(cost(percentile(counts, calls, 99)))
                .toString();
    }

    private long percentile(long[] counts, long calls, int percent) {
        long rank = Math.max(1, (long) Math.ceil(calls * percent / 100.0));
        long seen = 0;
        for (int i = 0; i < counts.length; i++) {
            seen += counts[i];
            if (seen >= rank) {
                return Math.max(min.get(), Math.min(max.get(), bucketMidpoint(i)));
            }
        }
        return max.get();
    }

    static int bucketIndex(long nanos) {
        if (nanos < SUB_COUNT) {
            return (int) nanos;
        }
        int shift = 63 - Long.numberOfLeadingZeros(nanos) - SUB_BITS;
        // nanos >>> shift is in [SUB_COUNT, 2 * SUB_COUNT)
        return Math.min(BUCKET_COUNT - 1, shift * SUB_COUNT + (int) (nanos >>> shift));
    }

    static long bucketMidpoint(int index) {
        if (index < SUB_COUNT) {
            return index;
        }
        int shift = index / SUB_COUNT - 1;
        long lower = (long) (index % SUB_COUNT + SUB_COUNT) << shift;
        return lower + ((1L << shift) >> 1);
    }

    private static String cost(long nanos) {
        return nanos < 1_000_000 ? format("%.3fus", nanos / 1e3) : format("%.3fms", nanos / 1e6);
    }

    private static String format(String pattern, double value) {
        return String.format(Locale.ROOT, pattern, value);
    }
}
