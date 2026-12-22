package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.TraceTransformer;
import w.web.message.TraceMessage;

import java.lang.instrument.Instrumentation;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;

class TraceExceptionTest {
    private final TraceTarget target = new TraceTarget();

    @BeforeAll
    static void install() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        new TraceTarget();
        Global.fillLoadedClasses();
    }

    @BeforeEach
    @AfterEach
    void reset() {
        Global.reset();
        TraceTransformer.traceCtx.remove();
    }

    @Test
    void calleeExceptionDoesNotSilenceLaterCalls() {
        TraceMessage message = trace("callsInner", 4);
        IllegalStateException expected = new IllegalStateException("same instance");
        Assertions.assertSame(expected,
                Assertions.assertThrows(IllegalStateException.class, () -> target.callsInner(expected)));
        Assertions.assertTrue(TraceTransformer.traceCtx.get().isEmpty());
        target.callsInner(null);
        target.callsInner(null);
        Assertions.assertEquals(3, summaries(message).size());
        // Failed calls count as hits too, so the fourth call reaches the limit.
        target.callsInner(null);
        Assertions.assertEquals(4, summaries(message).size());
        Assertions.assertTrue(Global.transformers.isEmpty());
    }

    @Test
    void throwCaughtInsideTheMethodIsNotAnExit() {
        TraceMessage message = trace("catchesOwnThrow", 100);
        Assertions.assertEquals(1, target.catchesOwnThrow());
        List<String> summaries = summaries(message);
        Assertions.assertEquals(1, summaries.size());
        Assertions.assertTrue(summaries.get(0).contains("#inner hit:1times"), summaries.get(0));
    }

    @Test
    void explicitThrowIsReportedOnce() {
        TraceMessage message = trace("throwsDirectly", 100);
        Assertions.assertThrows(IllegalStateException.class, target::throwsDirectly);
        Assertions.assertEquals(1, summaries(message).size());
        Assertions.assertTrue(TraceTransformer.traceCtx.get().isEmpty());
    }

    @Test
    void recursiveFailureClosesEveryLevelWithOneSummary() {
        TraceMessage message = trace("recursive", 100);
        Assertions.assertThrows(IllegalStateException.class, () -> target.recursive(3));
        Assertions.assertTrue(TraceTransformer.traceCtx.get().isEmpty());
        Assertions.assertEquals(1, summaries(message).size());
    }

    @Test
    void failingLambdaIsStillRecorded() {
        TraceMessage message = trace("failingLambda", 100);
        Assertions.assertEquals(-1, target.failingLambda());
        List<String> summaries = summaries(message);
        Assertions.assertEquals(1, summaries.size());
        String lambdaLine = java.util.Arrays.stream(summaries.get(0).split("\n"))
                .filter(line -> line.contains("#lambda$failingLambda$")).findFirst().orElse("");
        Assertions.assertTrue(lambdaLine.endsWith(", exception:1"), summaries.get(0));
    }

    @Test
    void escapingFailureIsAttributedToTheCallThatThrew() {
        TraceMessage message = trace("firstThenSecond", 100);
        Assertions.assertThrows(IllegalStateException.class, target::firstThenSecond);
        String summary = summaries(message).get(0);
        Assertions.assertTrue(line(summary, "#ok").endsWith("ms"), summary);
        Assertions.assertTrue(line(summary, "#inner").contains("hit:1times")
                && line(summary, "#inner").endsWith(", exception:1"), summary);
    }

    @Test
    void failureHandledByTheApplicationIsCountedOnce() {
        TraceMessage message = trace("retries", 100);
        Assertions.assertEquals(2, target.retries());
        String summary = summaries(message).get(0);
        Assertions.assertTrue(line(summary, "#inner").contains("hit:3times")
                && line(summary, "#inner").endsWith(", exception:2"), summary);
        Assertions.assertTrue(line(summary, "#ok").contains("hit:3times")
                && line(summary, "#ok").endsWith("ms"), summary);
    }

    @Test
    void ownThrowAndFilteredCallsAreNotBlamedOnAnEarlierCall() {
        TraceMessage own = trace("okThenThrows", 100);
        Assertions.assertThrows(IllegalStateException.class, target::okThenThrows);
        Assertions.assertFalse(summaries(own).get(0).contains("exception:"), summaries(own).get(0));
        TraceMessage filtered = trace("okThenParses", 100);
        Assertions.assertThrows(NumberFormatException.class, target::okThenParses);
        Assertions.assertFalse(summaries(filtered).get(0).contains("exception:"), summaries(filtered).get(0));
    }

    @Test
    void failedCallsAreShownEvenWhenZeroCostIsIgnored() {
        TraceMessage message = new TraceMessage();
        message.setSignature(TraceTarget.class.getName() + "#firstThenSecond");
        message.setIgnoreZero(true);
        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        Assertions.assertThrows(IllegalStateException.class, target::firstThenSecond);
        Assertions.assertTrue(summaries(message).get(0).contains("exception:1"), summaries(message).get(0));
    }

    @Test
    void constructorWithCallsBeforeSuperStillWorks() {
        TraceMessage message = new TraceMessage();
        message.setSignature(TraceChild.class.getName() + "#<init>");
        new TraceChild(false);
        Global.fillLoadedClasses();
        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        Assertions.assertEquals(7, new TraceChild(false).value);
        Assertions.assertThrows(IllegalStateException.class, () -> new TraceChild(true));
        List<String> summaries = Global.readLogs(message.getId(), 0, 500, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .filter(content -> content.contains(", total cost:")).collect(Collectors.toList());
        Assertions.assertEquals(2, summaries.size());
        Assertions.assertTrue(line(summaries.get(1), "#check").endsWith(", exception:1"), summaries.get(1));
    }

    private static String line(String summary, String method) {
        for (String line : summary.split("\n")) {
            if (line.startsWith(">>") && line.contains(method + " ")) {
                return line;
            }
        }
        throw new AssertionError(method + " not found in " + summary);
    }

    private static TraceMessage trace(String method, int maxHit) {
        TraceMessage message = new TraceMessage();
        message.setSignature(TraceTarget.class.getName() + "#" + method);
        message.setMaxHit(maxHit);
        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        return message;
    }

    private static List<String> summaries(TraceMessage message) {
        return Global.readLogs(message.getId(), 0, 500, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .filter(content -> content.startsWith(TraceTarget.class.getName()) && content.contains(", total cost:"))
                .collect(Collectors.toList());
    }

    static class TraceTarget {
        int callsInner(RuntimeException error) {
            return inner(error) + 1;
        }

        int inner(RuntimeException error) {
            if (error != null) {
                throw error;
            }
            return 0;
        }

        int catchesOwnThrow() {
            try {
                throw new IllegalStateException("caught");
            } catch (IllegalStateException e) {
                return inner(null) + 1;
            }
        }

        void throwsDirectly() {
            throw new IllegalStateException("direct");
        }

        int ok(int value) {
            return value;
        }

        int firstThenSecond() {
            return ok(1) + inner(new IllegalStateException("second"));
        }

        int retries() {
            for (int i = 0; ; i++) {
                try {
                    try {
                        inner(i < 2 ? new IllegalStateException("retry") : null);
                        return i;
                    } finally {
                        ok(i);
                    }
                } catch (IllegalStateException e) {
                    continue;
                }
            }
        }

        void okThenThrows() {
            ok(1);
            throw new IllegalStateException("own");
        }

        int okThenParses() {
            ok(1);
            return Integer.parseInt("not a number");
        }

        int recursive(int depth) {
            if (depth == 0) {
                inner(new IllegalStateException("deep"));
            }
            return recursive(depth - 1);
        }

        int failingLambda() {
            IntSupplier supplier = () -> inner(new IllegalStateException("lambda"));
            try {
                return supplier.getAsInt();
            } catch (IllegalStateException e) {
                return -1;
            }
        }
    }

    static class TraceParent {
        final int value;

        TraceParent(int value) {
            this.value = value;
        }
    }

    static class TraceChild extends TraceParent {
        TraceChild(boolean fail) {
            super(compute(fail ? 1 : 7));
            check(fail);
        }

        static int compute(int value) {
            return value;
        }

        static void check(boolean fail) {
            if (fail) {
                throw new IllegalStateException("check");
            }
        }
    }
}
