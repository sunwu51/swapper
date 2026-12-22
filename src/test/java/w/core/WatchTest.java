package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.WatchTransformer;
import w.web.message.DecompileMessage;
import w.web.message.WatchMessage;

import java.lang.instrument.Instrumentation;
import java.util.Arrays;

/**
 * @author Frank
 * @date 2024/6/24 23:06
 */
public class WatchTest {

    WatchTarget target = new WatchTarget();

    Swapper swapper = Swapper.getInstance();;

    @BeforeAll
    public static void setUp() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        Global.fillLoadedClasses();
        System.setProperty("maxHit", "3");
    }

    @BeforeEach
    public void reset() {
        Global.reset();
        Global.clearStash();
    }

    @Test
    public void test() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#voidMethodWithNoParams");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        WatchMessage msg2 = new WatchMessage();
        msg2.setPrintFormat(2);
        msg2.setSignature("w.core.WatchTarget#doubleMethodWithParams");
        Assertions.assertTrue(swapper.swap(msg2).isSuccess());
        WatchMessage msg3 = new WatchMessage();
        msg3.setSignature("w.core.WatchTarget#empty");
        Assertions.assertTrue(swapper.swap(msg3).isSuccess());

        WatchMessage msg4 = new WatchMessage();
        msg4.setSignature("w.core.WatchTarget#tryCatchTest");
        Assertions.assertTrue(swapper.swap(msg4).isSuccess());

        WatchMessage msg5 = new WatchMessage();
        msg5.setSignature("w.core.WatchTarget#readFile");
        Assertions.assertTrue(swapper.swap(msg5).isSuccess());
        target.voidMethodWithNoParams();
        target.doubleMethodWithParams(0.1324, 0.243543, 0.325432);
        target.empty();

        try {
            target.readFile("1.tdsafds");
        } catch (Exception e) {
            System.out.println(e.toString());
        }

        try {
            target.tryCatchTest("hello");
        } catch (Exception e) {
            System.out.println("success throw");
        }
        try {
            target.doubleMethodWithParams();
        } catch (Exception e) {
            System.out.println("success throw");
        }
    }

    @Test
    public void toStringTest() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#arrayReturn1");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        System.out.println(Arrays.toString(new WatchTarget().arrayReturn1()));

        new WatchTarget();
        WatchMessage msg2 = new WatchMessage();
        msg2.setSignature("w.core.WatchTarget#arrayReturn2");
        Assertions.assertTrue(swapper.swap(msg2).isSuccess());
        System.out.println(Arrays.toString(new WatchTarget().arrayReturn2()));

    }

    @Test
    public void returnArrTest() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#toString");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        System.out.println(new WatchTarget().toString());

        new WatchTarget();
        DecompileMessage msg2 = new DecompileMessage();
        msg2.setClassName("w.core.WatchTarget");
        Assertions.assertTrue(swapper.swap(msg2).isSuccess());

    }

    @Test
    public void runTest() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#run");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.run();
    }

    @Test
    public void watchLibraryFieldsRunOnCallerThreadWithoutScript() throws Exception {
        String logId = "library-watch-" + System.nanoTime();
        GroovyLibraries.Field thread = new GroovyLibraries.Field();
        thread.id = "watchHelpers.thread";
        thread.method = "threadName";
        GroovyLibraries.Field unused = new GroovyLibraries.Field();
        unused.id = "watchHelpers.unused";
        unused.method = "unused";
        GroovyLibraries.publish("watchHelpers",
                "def threadName(){w.Global.stash('library-thread',Thread.currentThread().name); return Thread.currentThread().name};"
                + "def unused(){w.Global.stash('library-unused',true)}",
                Arrays.asList(thread,unused), WatchTarget.class.getClassLoader());
        try {
            WatchMessage msg = new WatchMessage();
            msg.setSignature("w.core.WatchTarget#doubleMethodWithParams");
            msg.setId(logId);
            msg.setLibraryFields(java.util.Collections.singletonList(thread.id));
            Assertions.assertTrue(swapper.swap(msg).isSuccess());
            long since = System.currentTimeMillis();
            Thread caller = new Thread(() -> target.doubleMethodWithParams(0.25), "library-test-caller");
            caller.start();
            caller.join(5000);
            Assertions.assertFalse(caller.isAlive());
            Assertions.assertEquals("library-test-caller", Global.stash("library-thread"));
            Assertions.assertNull(Global.stash("library-unused"));
            Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                    .map(log -> String.valueOf(log.get("content")))
                    .anyMatch(content -> content.contains("fields:") && content.contains("library-test-caller")));
        } finally {
            GroovyLibraries.unload("watchHelpers");
        }
    }

    @Test
    public void watchShouldExposeGroovyArgumentsAndResult() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#doubleMethodWithParams");
        msg.setGroovy("w.Global.stash('watch-first', args[0][0]); return w.Global.stash('watch-res', result)");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.doubleMethodWithParams(0.25);

        Assertions.assertEquals(0.25, (Double) Global.stash("watch-first"), 0.0001);
        Assertions.assertEquals(0.25, (Double) Global.stash("watch-res"), 0.0001);
    }

    @Test
    public void watchShouldExposeGroovyException() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#readFile");
        msg.setGroovy("w.Global.stash(\"watch-exp\", error.getClass().getName())");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        try {
            WatchTarget.readFile("missing-watch-exp-file");
        } catch (Exception ignored) {
        }

        Assertions.assertEquals("java.nio.file.NoSuchFileException", Global.stash("watch-exp"));
    }

    @Test
    public void watchShouldLogEntryArgumentSnapshot() {
        String logId = "watch-entry-args-" + System.nanoTime();
        long since = System.currentTimeMillis();
        WatchTarget input = new WatchTarget();
        input.name = "before-watch";
        WatchMessage msg = new WatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#mutateArgument");
        msg.setGroovy("w.Global.stash(\"watch-exit-arg\", args[0].name)");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertEquals("after-watch", target.mutateArgument(input, "after-watch"));

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains(
                        "req:[name: before-watch, age: 0, after-watch], res:after-watch")));
        Assertions.assertEquals("after-watch", Global.stash("watch-exit-arg"));
    }
}
