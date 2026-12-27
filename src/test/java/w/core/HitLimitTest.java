package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.web.message.ClassTargetMessage;
import w.web.message.OuterWatchMessage;
import w.web.message.TraceMessage;
import w.web.message.WatchMessage;
import w.web.message.WatchScriptMessage;

import java.lang.instrument.Instrumentation;

class HitLimitTest {
    private static final String TARGET = HitTarget.class.getName();
    private final HitTarget target = new HitTarget();
    private String previousDefault;

    @BeforeAll
    static void install() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        new HitTarget();
        Global.fillLoadedClasses();
    }

    @BeforeEach
    void setUp() {
        previousDefault = System.getProperty("maxHit");
        System.setProperty("maxHit", "3");
        Global.reset();
    }

    @AfterEach
    void tearDown() {
        Global.reset();
        if (previousDefault == null) {
            System.clearProperty("maxHit");
        } else {
            System.setProperty("maxHit", previousDefault);
        }
    }

    @Test
    void requestLimitOverridesDefaultForEveryTool() {
        assertUninstalledAfter(watch(5), 5);
        assertUninstalledAfter(outerWatch(5), 5);
        assertUninstalledAfter(trace(5), 5);
        assertUninstalledAfter(watch(1), 1);
    }

    @Test
    void omittedLimitUsesDefault() {
        assertUninstalledAfter(watch(0), 3);
        assertUninstalledAfter(outerWatch(0), 3);
        assertUninstalledAfter(trace(0), 3);
    }

    @Test
    void limitsAreIndependentOnTheSameMethod() {
        Assertions.assertTrue(Swapper.getInstance().swap(watch(1)).isSuccess());
        Assertions.assertTrue(Swapper.getInstance().swap(watch(4)).isSuccess());
        target.outer();
        Assertions.assertEquals(1, Global.transformers.size());
        target.outer();
        target.outer();
        Assertions.assertEquals(1, Global.transformers.size());
        target.outer();
        Assertions.assertTrue(Global.transformers.isEmpty());
    }

    @Test
    void skippedCallsDoNotConsumeDefaultOrExplicitQuota() {
        System.clearProperty("maxHit");
        for (WatchScriptMessage message : new WatchScriptMessage[]{watch(0), outerWatch(1)}) {
            target.hide = true;
            message.setGroovy("if (target.hide) return skip(); return null");
            Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
            for (int i = 0; i < 101; i++) target.outer();
            Assertions.assertEquals(1, Global.transformers.size());
            target.hide = false;
            int limit = message instanceof WatchMessage ? 100 : 1;
            for (int i = 1; i < limit; i++) target.outer();
            Assertions.assertEquals(1, Global.transformers.size());
            target.outer();
            Assertions.assertTrue(Global.transformers.isEmpty());
        }
    }

    @Test
    void rejectsNegativeLimit() {
        for (ClassTargetMessage message : new ClassTargetMessage[]{watch(-1), outerWatch(-1), trace(-1)}) {
            Assertions.assertFalse(Swapper.getInstance().swap(message).isSuccess());
        }
    }

    private void assertUninstalledAfter(ClassTargetMessage message, int hits) {
        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        for (int i = 1; i <= hits; i++) {
            Assertions.assertEquals(1, Global.transformers.size(), message.getType() + " before hit " + i);
            target.outer();
        }
        Assertions.assertTrue(Global.transformers.isEmpty(), message.getType() + " after hit " + hits);
    }

    private static WatchMessage watch(int maxHit) {
        WatchMessage message = new WatchMessage();
        message.setSignature(TARGET + "#outer");
        message.setMaxHit(maxHit);
        return message;
    }

    private static OuterWatchMessage outerWatch(int maxHit) {
        OuterWatchMessage message = new OuterWatchMessage();
        message.setSignature(TARGET + "#outer");
        message.setInnerSignature(TARGET + "#inner");
        message.setMaxHit(maxHit);
        return message;
    }

    private static TraceMessage trace(int maxHit) {
        TraceMessage message = new TraceMessage();
        message.setSignature(TARGET + "#outer");
        message.setMaxHit(maxHit);
        return message;
    }

    static class HitTarget {
        public boolean hide;

        int outer() {
            return inner() + 1;
        }

        int inner() {
            return 1;
        }
    }
}
