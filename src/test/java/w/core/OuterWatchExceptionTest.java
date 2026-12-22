package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.OuterWatchTransformer;
import w.util.RequestUtils;
import w.web.message.OuterWatchMessage;
import w.web.message.WatchMessage;

import java.lang.instrument.Instrumentation;

class OuterWatchExceptionTest {
    private final OuterTarget target = new OuterTarget();

    @BeforeAll
    static void install() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        new OuterTarget();
        Global.fillLoadedClasses();
    }

    @BeforeEach
    @AfterEach
    void reset() {
        Global.reset();
        OuterWatchTransformer.outerWatchCtx.remove();
    }

    @Test
    void callbackAfterFailedOuterMethodIsNotRecorded() {
        OuterWatchMessage message = watch("savesCallback");
        IllegalStateException expected = new IllegalStateException("same instance");
        Assertions.assertSame(expected,
                Assertions.assertThrows(IllegalStateException.class, () -> target.savesCallback(expected)));
        Assertions.assertEquals(1, hits(message));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
        target.callback.run();
        Assertions.assertEquals(1, hits(message));
        target.savesCallback(null);
        Assertions.assertEquals(2, hits(message));
    }

    @Test
    void callAfterThrowCaughtInsideIsRecorded() {
        OuterWatchMessage message = watch("catchesOwnThrow");
        Assertions.assertEquals(1, target.catchesOwnThrow());
        Assertions.assertEquals(1, hits(message));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
    }

    @Test
    void failingInnerCallIsRecordedAndClosesTheOuterMethod() {
        OuterWatchMessage message = watch("innerFails");
        Assertions.assertThrows(IllegalStateException.class, target::innerFails);
        Assertions.assertEquals(1, hits(message));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
    }

    @Test
    void failingInnerCallInsideApplicationTryIsRecorded() {
        OuterWatchMessage message = watch("catchesInnerFailure");
        Assertions.assertEquals(-1, target.catchesInnerFailure());
        Assertions.assertEquals(1, hits(message));
        Assertions.assertNull(RequestUtils.getCurTraceId());
    }

    @Test
    void stackedWatchesAllRecordTheFailingInnerCall() {
        WatchMessage outermost = new WatchMessage();
        outermost.setSignature(OuterTarget.class.getName() + "#innerFails");
        Assertions.assertTrue(Swapper.getInstance().swap(outermost).isSuccess());
        OuterWatchMessage first = watch("innerFails");
        OuterWatchMessage second = watch("innerFails");
        Assertions.assertThrows(IllegalStateException.class, target::innerFails);
        Assertions.assertEquals(1, hits(first));
        Assertions.assertEquals(1, hits(second));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
        Assertions.assertNull(RequestUtils.getCurTraceId());
    }

    private static OuterWatchMessage watch(String method) {
        OuterWatchMessage message = new OuterWatchMessage();
        message.setSignature(OuterTarget.class.getName() + "#" + method);
        message.setInnerSignature(OuterTarget.class.getName() + "#inner");
        message.setMaxHit(100);
        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        return message;
    }

    private static long hits(OuterWatchMessage message) {
        return Global.readLogs(message.getId(), 0, 500, 0).stream()
                .filter(log -> String.valueOf(log.get("content")).contains(", req: ")).count();
    }

    static class OuterTarget {
        Runnable callback;

        void savesCallback(RuntimeException error) {
            callback = () -> inner(null);
            callback.run();
            fail(error);
        }

        int catchesOwnThrow() {
            try {
                throw new IllegalStateException("caught");
            } catch (IllegalStateException e) {
                return inner(null) + 1;
            }
        }

        int catchesInnerFailure() {
            try {
                return inner(new IllegalStateException("inner"));
            } catch (IllegalStateException e) {
                return -1;
            }
        }

        int innerFails() {
            return inner(new IllegalStateException("inner"));
        }

        int inner(RuntimeException error) {
            fail(error);
            return 0;
        }

        void fail(RuntimeException error) {
            if (error != null) {
                throw error;
            }
        }
    }
}
