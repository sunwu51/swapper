package w.core.diagnostic;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;

class MonitorStatsTest {
    private static final long SECOND = 1_000_000_000L;
    private static final long MS = 1_000_000L;

    @Test
    void summarizesKnownLatencies() {
        MonitorStats stats = new MonitorStats("id", "a.B#c", 10);
        stats.start(-5);
        for (int i = 1; i <= 100; i++) {
            stats.exit(stats.enter(i), i + i * MS, i <= 5);
        }
        String text = stats.finish(20 * SECOND);
        Assertions.assertTrue(text.startsWith("Monitor a.B#c, window: 10.0s\n"), text);
        Assertions.assertTrue(text.contains(
                "calls: 100, success: 95, exception: 5 (5.00%), qps: 10.00, unfinished: 0"), text);
        Assertions.assertTrue(text.contains("min 1.000ms, avg 50.500ms, max 100.000ms"), text);
        assertPercentile(text, "p50", 50);
        assertPercentile(text, "p95", 95);
        assertPercentile(text, "p99", 99);
        Assertions.assertNull(stats.finish(20 * SECOND));
    }

    @Test
    void countsOnlyCallsInsideTheWindow() {
        MonitorStats stats = new MonitorStats("id", "a.B#c", 1);
        Assertions.assertEquals(MonitorStats.NOT_RECORDED, stats.enter(0));
        Assertions.assertNull(stats.finish(0));
        stats.start(0);
        long crossing = stats.enter(SECOND - 1);
        Assertions.assertEquals(MonitorStats.NOT_RECORDED, stats.enter(SECOND));
        stats.exit(crossing, SECOND + 1, false);
        String text = stats.finish(2 * SECOND);
        Assertions.assertTrue(text.contains("calls: 0, success: 0, exception: 0 (0.00%), qps: 0.00, unfinished: 1"), text);
        Assertions.assertTrue(text.contains("no completed calls"), text);
    }

    @Test
    void earlyStopUsesElapsedTimeForQps() {
        MonitorStats stats = new MonitorStats("id", "a.B#c", 60);
        stats.start(0);
        for (int i = 0; i < 10; i++) {
            stats.exit(stats.enter(0), MS, false);
        }
        String text = stats.finish(2 * SECOND);
        Assertions.assertTrue(text.contains("window: 2.0s (stopped early)"), text);
        Assertions.assertTrue(text.contains("qps: 5.00"), text);
    }

    @Test
    void showsMicrosecondsForFastMethods() {
        MonitorStats stats = new MonitorStats("id", "a.B#c", 1);
        stats.start(0);
        stats.exit(stats.enter(0), 1_500, false);
        String text = stats.finish(SECOND);
        Assertions.assertTrue(text.contains("min 1.500us, avg 1.500us, max 1.500us"), text);
        Assertions.assertTrue(text.contains("p50 1.500us"), text);
    }

    @Test
    void bucketsKeepDocumentedPrecision() {
        int previous = -1;
        for (long value = 1; value < 3600 * SECOND; value += Math.max(1, value / 100)) {
            int index = MonitorStats.bucketIndex(value);
            Assertions.assertTrue(index >= previous);
            previous = index;
            double error = Math.abs(MonitorStats.bucketMidpoint(index) - value) / (double) value;
            Assertions.assertTrue(error <= 0.016, value + " error " + error);
        }
        Assertions.assertDoesNotThrow(() -> MonitorStats.bucketIndex(Long.MAX_VALUE));
    }

    @Test
    void concurrentCallsAreNotLost() throws Exception {
        MonitorStats stats = new MonitorStats("id", "a.B#c", 10);
        stats.start(0);
        CountDownLatch go = new CountDownLatch(1);
        Thread[] threads = new Thread[8];
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                for (int i = 0; i < 20_000; i++) {
                    stats.exit(stats.enter(0), MS, i % 4 == 0);
                }
            });
            threads[t].start();
        }
        go.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
        String text = stats.finish(10 * SECOND);
        Assertions.assertTrue(text.contains("calls: 160000, success: 120000, exception: 40000"), text);
    }

    private static void assertPercentile(String text, String name, double expected) {
        String value = text.substring(text.indexOf(name + " ") + name.length() + 1);
        double actual = Double.parseDouble(value.substring(0, value.indexOf("ms")));
        Assertions.assertEquals(expected, actual, expected * 0.016, text);
    }
}
