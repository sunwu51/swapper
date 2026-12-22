package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.BaseClassTransformer;
import w.core.model.MonitorTransformer;
import w.core.model.SwapResult;
import w.web.message.MonitorMessage;
import w.web.message.WatchMessage;

import java.lang.instrument.Instrumentation;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

class MonitorTest {
    private final Swapper swapper = Swapper.getInstance();
    private final MonitorTarget target = new MonitorTarget();

    @BeforeAll
    static void setUp() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        new MonitorTarget();
        Global.fillLoadedClasses();
    }

    @BeforeEach
    @AfterEach
    void reset() {
        Global.reset();
    }

    @Test
    void expiresWithOneSummaryAndNoPerCallLogs() throws Exception {
        MonitorMessage message = message("work", 1);
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        UUID uuid = monitor().getUuid();
        int installLogs = Global.readLogs(message.getId(), 0, 500, 0).size();
        // More calls than the Watch/Trace hit limit, which must not end the monitor.
        int calls = Global.getMaxHit() * 3;
        for (int i = 0; i < calls; i++) {
            Assertions.assertEquals(i + 1L, target.work(i));
        }
        Assertions.assertEquals(installLogs, Global.readLogs(message.getId(), 0, 500, 0).size());

        long deadline = System.currentTimeMillis() + 10_000;
        while (DiagnosticRuntime.isRegistered(uuid.toString()) || !Global.transformers.isEmpty()) {
            Assertions.assertTrue(System.currentTimeMillis() < deadline, "monitor did not expire");
            Thread.sleep(20);
        }
        List<String> summaries = summaries(message);
        Assertions.assertEquals(1, summaries.size());
        Assertions.assertTrue(summaries.get(0).contains("window: 1.0s\ncalls: " + calls + ", success: " + calls),
                summaries.get(0));
        Assertions.assertEquals(8L, target.work(7));
    }

    @Test
    void countsOnlyExceptionsThatLeaveTheMethod() {
        MonitorMessage caught = message("catchInside", 60);
        MonitorMessage thrown = message("fail", 60);
        Assertions.assertTrue(swapper.swap(caught).isSuccess());
        Assertions.assertTrue(swapper.swap(thrown).isSuccess());
        Assertions.assertEquals("caught", target.catchInside());
        IllegalStateException expected = new IllegalStateException("same instance");
        Assertions.assertSame(expected,
                Assertions.assertThrows(IllegalStateException.class, () -> target.fail(expected)));
        Global.reset();
        Assertions.assertTrue(summary(caught).contains("calls: 1, success: 1, exception: 0"), summary(caught));
        Assertions.assertTrue(summary(thrown).contains("calls: 1, success: 0, exception: 1 (100.00%)"), summary(thrown));
        Assertions.assertTrue(summary(thrown).contains("stopped early"));
    }

    @Test
    void aggregatesOverloadsAndRecursionButSkipsBridgeMethods() {
        MonitorMessage overloaded = message("overloaded", 60);
        MonitorMessage recursive = message("recursive", 60);
        MonitorMessage bridged = message("get", 60);
        for (MonitorMessage message : new MonitorMessage[]{overloaded, recursive, bridged}) {
            SwapResult result = swapper.swap(message);
            Assertions.assertTrue(result.isSuccess(), result.getMessage());
        }
        MonitorTarget.overloaded(1);
        MonitorTarget.overloaded(1.5, 2L);
        target.recursive(3);
        Assertions.assertEquals("value", ((Supplier<?>) target).get());
        Global.reset();
        Assertions.assertTrue(summary(overloaded).contains("calls: 2,"), summary(overloaded));
        Assertions.assertTrue(summary(recursive).contains("calls: 4,"), summary(recursive));
        Assertions.assertTrue(summary(bridged).contains("calls: 1,"), summary(bridged));
    }

    @Test
    void deletingMonitorKeepsWatchOnTheSameMethod() {
        WatchMessage watch = new WatchMessage();
        watch.setSignature(MonitorTarget.class.getName() + "#work");
        MonitorMessage message = message("work", 60);
        Assertions.assertTrue(swapper.swap(watch).isSuccess());
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        target.work(1);
        Global.deleteTransformer(monitor().getUuid());
        target.work(2);
        Assertions.assertTrue(summary(message).contains("calls: 1,"), summary(message));
        long hits = Global.readLogs(watch.getId(), 0, 500, 0).stream()
                .filter(log -> String.valueOf(log.get("content")).contains("req:")).count();
        Assertions.assertEquals(2, hits);
        Assertions.assertEquals(1, Global.transformers.size());
    }

    @Test
    void rejectsInvalidRequests() {
        for (int duration : new int[]{0, -1, MonitorTransformer.MAX_DURATION_SECONDS + 1}) {
            Assertions.assertFalse(swapper.swap(message("work", duration)).isSuccess());
        }
        Assertions.assertFalse(swapper.swap(message("missing", 1)).isSuccess());
        MonitorMessage noMethod = new MonitorMessage();
        noMethod.setSignature("NoMethod");
        Assertions.assertFalse(swapper.swap(noMethod).isSuccess());
        Assertions.assertTrue(Global.transformers.isEmpty());
    }

    private static MonitorMessage message(String method, int duration) {
        MonitorMessage message = new MonitorMessage();
        message.setSignature(MonitorTarget.class.getName() + "#" + method);
        message.setDuration(duration);
        return message;
    }

    private static BaseClassTransformer monitor() {
        return Global.transformers.stream().filter(MonitorTransformer.class::isInstance).findFirst()
                .orElseThrow(AssertionError::new);
    }

    private static List<String> summaries(MonitorMessage message) {
        return Global.readLogs(message.getId(), 0, 500, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .filter(content -> content.startsWith("Monitor "))
                .collect(Collectors.toList());
    }

    private static String summary(MonitorMessage message) {
        List<String> summaries = summaries(message);
        Assertions.assertEquals(1, summaries.size());
        return summaries.get(0);
    }

    static class MonitorTarget implements Supplier<String> {
        long work(int value) {
            return value + 1L;
        }

        String catchInside() {
            try {
                throw new IllegalStateException("inner");
            } catch (IllegalStateException e) {
                return "caught";
            }
        }

        void fail(RuntimeException error) {
            throw error;
        }

        static int overloaded(int value) {
            return value;
        }

        static double overloaded(double value, long other) {
            return value + other;
        }

        int recursive(int depth) {
            return depth == 0 ? 0 : recursive(depth - 1);
        }

        @Override
        public String get() {
            return "value";
        }
    }
}
