package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import w.Global;
import w.core.constant.Codes;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.OuterWatchResult;
import w.core.model.SwapResult;
import w.web.message.*;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.util.Arrays;


/**
 * @author Frank
 * @date 2024/4/21 10:57
 */
class SwapperTest {

    Swapper swapper = Swapper.getInstance();

    TestClass t = new TestClass();

    R r = new R();
    R2 r2 = new R2();

    WatchTarget target = new WatchTarget();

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
    }

    @Test
    public void watchTest() {
        WatchMessage watchMessage = new WatchMessage();

        watchMessage.setSignature("w.core.WatchTarget#voidMethodWithNoParams");
        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
        target.voidMethodWithNoParams();

//
//        watchMessage.setSignature("w.core.MyInterface#interfaceMethod");
//        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
//
//        watchMessage = new WatchMessage();
//        watchMessage.setSignature("w.core.R#interfaceMethod");
//        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
//
//
////        watchMessage = new WatchMessage();
////        watchMessage.setSignature("w.core.AbstractService#normalParentMethod");
////        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
//
////        watchMessage = new WatchMessage();
////        watchMessage.setSignature("w.core.MyInterface#interfaceDefaultMethod");
////        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
//
//        r.abstractParentMethod();
//        r.interfaceMethod();
//        r.normalParentMethod();
//        r.interfaceDefaultMethod();
//        r2.normalParentMethod();
//        r2.interfaceDefaultMethod();
//
////        WatchMessage watchMessage = new WatchMessage();
////        watchMessage.setSignature("w.core.TestClass#hello");
////        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
////        new TestClass().hello("frank", "david", "Smith");
////        new TestClass().hello("frank", "david", "Smith");
////        new TestClass().hello("frank", "david", "Smith");
////        new TestClass().hello("frank", "david", "Smith");
////        new TestClass().hello("frank", "david", "Smith");
//
//        watchMessage = new WatchMessage();
//        watchMessage.setSignature("w.core.TestClass#generateRandom");
//        Assertions.assertTrue(swapper.swap(watchMessage).isSuccess());
//        new TestClass().generateRandom();
    }

    @Test
    public void watchMethodNotFoundShouldReturnApplyFailure() {
        WatchMessage watchMessage = new WatchMessage();
        watchMessage.setSignature("w.core.WatchTarget#methodNotFound");

        SwapResult result = swapper.swap(watchMessage);

        Assertions.assertFalse(result.isSuccess());
        Assertions.assertTrue(result.getMessage().contains("Method not declared here"));
        Assertions.assertTrue(result.getApplyResults().isEmpty());
    }

    @Test
    public void watchShouldResolveTargetFromDefaultClassLoader() throws Exception {
        String className = "w.core.LazyWatchTarget";
        WatchMessage watchMessage = new WatchMessage();
        watchMessage.setSignature(className + "#ping");

        SwapResult result = swapper.swap(watchMessage);

        Assertions.assertTrue(result.isSuccess(), result.getMessage());
        Object target = Class.forName(className, true, Global.getClassLoader()).newInstance();
        Assertions.assertEquals("pong", target.getClass().getMethod("ping").invoke(target));
    }

    @Test
    public void outerWatchTest() {
        OuterWatchMessage message = new OuterWatchMessage();
        message.setSignature("w.core.TestClass#wrapperHello");
        message.setInnerSignature("*#hello");
        SwapResult result = swapper.swap(message);
        Assertions.assertTrue(result.isSuccess());
        OuterWatchResult outerWatchResult = (OuterWatchResult) result.getData();
        Assertions.assertEquals(1, outerWatchResult.getInspectedCalls().size());
        OuterWatchResult.InspectedCall inspectedCall = outerWatchResult.getInspectedCalls().get(0);
        Assertions.assertTrue(inspectedCall.getLine() > 0);
        Assertions.assertEquals("w.core.TestClass#wrapperHello", inspectedCall.getOuterSignature());
        Assertions.assertEquals("w.core.TestClass#hello", inspectedCall.getInnerSignature());
        t.wrapperHello("world");
        t.wrapperHello("world");
        t.wrapperHello("world");
        t.wrapperHello("world");
    }

    @Test
    public void traceTest() {
        TraceMessage message = new TraceMessage();
        message.setSignature("w.core.TestClass#wrapperHello");
        message.setIgnoreZero(false);
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        t.wrapperHello("world");
    }

    @Test
    public void changeBodyTest() {
        // javassist test
        ChangeBodyMessage message = new ChangeBodyMessage();
        message.setClassName("w.core.TestClass");
        message.setMethod("wrapperHello");
        message.setMode(Codes.CHANGE_BODY_MODE_USE_JAVASSIST);
        message.setParamTypes(Arrays.asList("java.lang.String"));
        message.setBody("{return java.util.UUID.randomUUID().toString();}");
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        Assertions.assertTrue(t.wrapperHello("world").length() > 30);
        System.out.println(t.wrapperHello("world"));

    }

    @Test
    public void changeBodyAsmTest() {
        // asm test
        ChangeBodyMessage message = new ChangeBodyMessage();
        message.setClassName("w.core.TestClass");
        message.setMethod("wrapperHello");
        message.setMode(Codes.CHANGE_BODY_MODE_USE_ASM);
        message.setParamTypes(Arrays.asList("java.lang.String"));
        message.setBody("{return \"arg=\" + $1 + \", uuid=\" + java.util.UUID.randomUUID().toString();}");
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        Assertions.assertTrue(t.wrapperHello("world").length() > 30);
        System.out.println(t.wrapperHello("world"));
    }

    @Test
    public void changeResultJavassistTest() {
        ChangeResultMessage message = new ChangeResultMessage();
        message.setClassName("w.core.TestClass");
        message.setMethod("wrapperHello");
        message.setParamTypes(Arrays.asList("java.lang.String"));
        message.setInnerClassName("*");
        message.setInnerMethod("hello");
        message.setMode(Codes.CHANGE_RESULT_MODE_USE_JAVASSIST);
        message.setBody("{$_ = java.util.UUID.randomUUID().toString();}");
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        Assertions.assertTrue(t.wrapperHello("world").length() > 30);
    }

    @Test
    public void execTest() throws Exception {
        ExecMessage message = new ExecMessage();
        message.setBody("package w; public class Exec{ public void exec() { w.Global.info(\"hello\");}  }");
        ExecBundle.changeBodyAndInvoke(message.getBody());
    }

    @Test
    public void traceRecursiveTest() {
        System.setProperty("maxHit", "322");

        TraceMessage message = new TraceMessage();
        message.setSignature("w.core.R#recursive");
        message.setIgnoreZero(false);
        Assertions.assertTrue(swapper.swap(message).isSuccess());
        for (int i = 0; i < 10; i++) {
            r.recursive(3);
        }
    }


    public String asmTest() {
        if (1 >= 0) {
            Global.info(1);
        }
        return "1";
    }
}
