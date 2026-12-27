package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.slf4j.MDC;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.OuterWatchResult;
import w.core.model.OuterWatchTransformer;
import w.core.model.SwapResult;
import w.web.message.OuterWatchMessage;
import w.web.message.WatchMessage;

import java.lang.instrument.Instrumentation;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * @author Frank
 * @date 2024/6/24 23:06
 */
public class OuterWatchTest {

    WatchTarget target = new WatchTarget();

    ChangeTarget changeTarget = new ChangeTarget();

    Swapper swapper = Swapper.getInstance();;

    @BeforeAll
    public static void setUp() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        Global.fillLoadedClasses();
        System.setProperty("maxHit", "10");
    }

    @BeforeEach
    public void reset() {
        Global.reset();
        Global.clearStash();
        OuterWatchTransformer.outerWatchCtx.remove();
    }

    @Test
    public void test() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.WatchTarget#subMethodCall");
        msg.setInnerSignature("w.core.WatchTarget#getAge");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());


        OuterWatchMessage msg2 = new OuterWatchMessage();
        msg2.setSignature("w.core.WatchTarget#subMethodCall");
        msg2.setInnerSignature("*#add");
        msg2.setPrintFormat(2);
        Assertions.assertTrue(swapper.swap(msg2).isSuccess());

        OuterWatchMessage msg3 = new OuterWatchMessage();
        msg3.setSignature("w.core.WatchTarget#subMethodCall");
        msg3.setInnerSignature("*#div");
        msg3.setPrintFormat(2);
        Assertions.assertTrue(swapper.swap(msg3).isSuccess());

         try {
             target.subMethodCall();
         } catch (Exception e) {
             System.out.println("\033[32m" + e.toString() + "\033[0m");
         }
    }

    @Test
    public void expTest() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.WatchTarget#subMethodCallExp");
        msg.setInnerSignature("*#readFile");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.doubleMethodWithParams(0.1);

    }

    @Test
    public void doubleReturnAndArrayParam2() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#doubleMethodWithParams");
        msg.setPrintFormat(2);
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.doubleMethodWithParams(0.1);
    }

    @Test
    public void outerWatchShouldLogEntryArgumentSnapshot() {
        String logId = "outer-entry-args-" + System.nanoTime();
        long since = System.currentTimeMillis();
        WatchTarget input = new WatchTarget();
        input.name = "before-outer";
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#callMutateArgument");
        msg.setInnerSignature("w.core.WatchTarget#mutateArgument");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertEquals("after-outer", target.callMutateArgument(input, "after-outer"));

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains(
                        "req: [name: before-outer, age: 0, after-outer], res: after-outer")));
    }

    @Test
    public void outerWatchShouldNotPrintLvtByDefault() {
        String logId = "outer-lvt-default-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#callOw1WithLocals");
        msg.setInnerSignature("*#ow1");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertEquals(31, target.callOw1WithLocals());

        List<String> contents = Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .collect(java.util.stream.Collectors.toList());
        Assertions.assertTrue(contents.stream().anyMatch(content -> content.contains("req: [10, 20]")));
        Assertions.assertFalse(contents.stream().anyMatch(content -> content.contains(", lvt: ")));
    }

    @Test
    public void outerWatchShouldPrintLvtUsingToString() {
        String logId = "outer-lvt-string-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#callOw1WithLocals");
        msg.setInnerSignature("*#ow1");
        msg.setPrintLvt(true);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertEquals(31, target.callOw1WithLocals());

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("lvt: {a=10, b=20}")));
    }

    @Test
    public void outerWatchShouldPrintLvtUsingJson() {
        String logId = "outer-lvt-json-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#callOw1WithLocals");
        msg.setInnerSignature("*#ow1");
        msg.setPrintLvt(true);
        msg.setPrintFormat(2);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertEquals(31, target.callOw1WithLocals());

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("lvt: {")
                        && content.contains("\"a\":10")
                        && content.contains("\"b\":20")));
    }

    @Test
    public void outerWatchShouldPrintParameterAndLocalFromLvt() {
        String logId = "outer-lvt-parameter-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#callOw1WithParameterAndLocal");
        msg.setInnerSignature("*#ow1");
        msg.setPrintLvt(true);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertEquals(31, target.callOw1WithParameterAndLocal(10));

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("lvt: {a=10, b=20}")));
    }

    @Test
    public void outerWatchLvtShouldRemapLocalsAllocatedAfterEarlierCallSite() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.WatchTarget#printlnWithLaterLocals");
        msg.setInnerSignature("java.io.PrintStream#println");
        msg.setPrintLvt(true);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        Assertions.assertDoesNotThrow(target::printlnWithLaterLocals);
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void kotlinOuterWatchExposesLocalsAndMdc() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.WatchTarget#callOw1WithLocals");
        msg.setInnerSignature("*#ow1");
        msg.setPrintLvt(true);
        msg.setScriptOnly(true);
        msg.setEngine("kotlin");
        msg.setLibraries(java.util.Collections.singletonMap("checks", "fun valid(line: Int) = line > 0"));
        msg.setScript("check(valid(line))\n"
                + "val sum = (locals[\"a\"] as Int) + (locals[\"b\"] as Int)\n"
                + "return sum.toString() + \"|\" + mdc[\"requestId\"]");
        SwapResult installed = swapper.swap(msg);
        Assertions.assertTrue(installed.isSuccess(), installed.getMessage());
        try {
            MDC.put("requestId", "outer");
            Assertions.assertEquals(31, target.callOw1WithLocals());
            Assertions.assertTrue(Global.readLogs(msg.getId(), 0, 20, 0).stream()
                    .anyMatch(log -> "30|outer".equals(log.get("content"))));
        } finally {
            MDC.clear();
            Global.reset();
        }
    }

    @Test
    public void outerGroovyExposesLvtEvenWithScriptOnly() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId("groovy-lvt");
        msg.setSignature("w.core.WatchTarget#callOw1WithLocals");
        msg.setInnerSignature("*#ow1");
        msg.setPrintLvt(true);
        msg.setScriptOnly(true);
        msg.setGroovy("return [locals.a + locals.b, mdc.requestId, binding.hasVariable('ctx')].join('|')");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        try {
            MDC.put("requestId", "outer");
            Assertions.assertEquals(31, target.callOw1WithLocals());
        } finally {
            MDC.clear();
        }
        Assertions.assertTrue(Global.readLogs(msg.getId(), 0, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(s -> s.equals("30|outer|true")));
    }

    @Test
    public void outerGroovyUsesInnerArgumentsAndOuterTarget() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId("groovy-outer");
        msg.setSignature("w.core.WatchTarget#ow1");
        msg.setInnerSignature("*#add");
        msg.setGroovy("assert !binding.hasVariable('locals'); "
                + "return [target.name, args[0], result, error, line != null, cost >= 0].join('|')");
        msg.setScriptOnly(true);
        target.name = "outer";
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.ow1(1, 2);
        Assertions.assertTrue(Global.readLogs(msg.getId(), 0, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(s -> s.startsWith("outer|") && s.contains("|4.0|null|true|true") && !s.contains("req:")));
    }

    @Test
    public void watchShouldLogGroovyValueFromThisRoot() {
        String logId = "watch-groovy-" + System.nanoTime();
        long since = System.currentTimeMillis();
        target.name = "watch-groovy-name";
        WatchMessage msg = new WatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#doubleMethodWithParams");
        msg.setGroovy("target.name");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.doubleMethodWithParams(0.1);

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("groovy:watch-groovy-name")));
    }

    @Test
    public void outerWatchShouldLogGroovyValueFromThisRoot() {
        String logId = "outer-watch-groovy-" + System.nanoTime();
        long since = System.currentTimeMillis();
        target.name = "outer-watch-groovy-name";
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.WatchTarget#ow1");
        msg.setInnerSignature("*#add");
        msg.setGroovy("target.name");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.ow1(1, 2);

        Assertions.assertTrue(Global.readLogs(logId, since, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("groovy:outer-watch-groovy-name")));
    }

    @Test
    public void outerWatchShouldExposeGroovyArgumentsAndResult() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.WatchTarget#ow1");
        msg.setInnerSignature("*#add");
        msg.setGroovy("w.Global.stash('outer-first', args[0]); return w.Global.stash('outer-res', result)");

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.ow1(1, 2);

        Assertions.assertEquals(4.0, (Double) Global.stash("outer-res"), 0.0001);
        Assertions.assertEquals(3L, Global.stash("outer-first"));
    }

    @Test
    public void toStringTest() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#toString");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        System.out.println(new WatchTarget().toString());
    }

    @Test
    public void runTest() {
        WatchMessage msg = new WatchMessage();
        msg.setSignature("w.core.WatchTarget#run");
        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        target.run();
    }

    @Test
    public void includeNestedShouldCollectLambdaTargets() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.ChangeTarget#outerWatchLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);
        OuterWatchTransformer transformer = new OuterWatchTransformer(msg);

        transformer.prepareNestedTargets(Collections.singleton(ChangeTarget.class));
        Map<String, Set<String>> targetMethods = transformer.getTargetMethods();

        Assertions.assertTrue(targetMethods.get("w.core.ChangeTarget").stream()
                .anyMatch(method -> method.startsWith("lambda$outerWatchLambdaTest$")));
    }

    @Test
    public void includeNestedShouldWatchSynchronousLambdaInnerCall() {
        String logId = "outer-watch-nested-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.ChangeTarget#outerWatchLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        try {
            MDC.put("outerWatchLogId", logId);
            Assertions.assertEquals("outerWatchLambdaTest", changeTarget.outerWatchLambdaTest());
        } finally {
            MDC.clear();
        }
        List<Map<String, Object>> logs = Global.readLogs(logId, since, 20, 0);

        Assertions.assertTrue(logs.stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("user will save")));
        Assertions.assertTrue(logs.stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("outerWatchLogId=" + logId)));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
    }

    @Test
    public void includeNestedShouldCollectRecursiveLambdaTargets() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.ChangeTarget#outerWatchNestedLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);
        OuterWatchTransformer transformer = new OuterWatchTransformer(msg);

        transformer.prepareNestedTargets(Collections.singleton(ChangeTarget.class));
        Map<String, Set<String>> targetMethods = transformer.getTargetMethods();

        Set<String> methods = targetMethods.get("w.core.ChangeTarget");
        // javac names the outer lambda lambda$<method>$N and, depending on the
        // compiler version, the inner nested lambda either lambda$<method>$N or
        // lambda$null$N, so count all collected lambda methods instead of one prefix.
        long lambdaMethodCount = methods.stream()
                .filter(method -> method.startsWith("lambda$"))
                .count();
        Assertions.assertEquals(2, lambdaMethodCount);
    }

    @Test
    public void includeNestedShouldWatchNestedLambdaInnerCall() {
        String logId = "outer-watch-nested-recursive-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.ChangeTarget#outerWatchNestedLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        try {
            MDC.put("outerWatchLogId", logId);
            Assertions.assertEquals("outerWatchNestedLambdaTest", changeTarget.outerWatchNestedLambdaTest());
        } finally {
            MDC.clear();
        }
        List<Map<String, Object>> logs = Global.readLogs(logId, since, 20, 0);

        Assertions.assertTrue(logs.stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("user will save")));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
    }

    @Test
    public void includeNestedShouldCollectLambdaInsideAnonymousClassTarget() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.ChangeTarget#outerWatchLambdaInAnonymousTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);
        OuterWatchTransformer transformer = new OuterWatchTransformer(msg);

        transformer.prepareNestedTargets(Collections.singleton(ChangeTarget.class));
        Map<String, Set<String>> targetMethods = transformer.getTargetMethods();

        boolean found = targetMethods.entrySet().stream()
                .filter(entry -> entry.getKey().matches("w\\.core\\.ChangeTarget\\$\\d+"))
                .anyMatch(entry -> entry.getValue().stream()
                        .anyMatch(method -> method.startsWith("lambda$")));
        Assertions.assertTrue(found);
    }

    @Test
    public void includeNestedShouldWatchLambdaInsideAnonymousInnerCall() {
        String logId = "outer-watch-anonymous-lambda-" + System.nanoTime();
        long since = System.currentTimeMillis();
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setId(logId);
        msg.setSignature("w.core.ChangeTarget#outerWatchLambdaInAnonymousTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);

        Assertions.assertTrue(swapper.swap(msg).isSuccess());
        try {
            MDC.put("outerWatchLogId", logId);
            Assertions.assertEquals("outerWatchLambdaInAnonymousTest", changeTarget.outerWatchLambdaInAnonymousTest());
        } finally {
            MDC.clear();
        }
        List<Map<String, Object>> logs = Global.readLogs(logId, since, 20, 0);

        Assertions.assertTrue(logs.stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("user will save")));
        Assertions.assertTrue(OuterWatchTransformer.outerWatchCtx.get().isEmpty());
    }

    @Test
    public void outerWatchResultShouldReportReadableLambdaOuterDisplay() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.ChangeTarget#outerWatchNestedLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);

        SwapResult swapResult = swapper.swap(msg);
        Assertions.assertTrue(swapResult.isSuccess());
        Assertions.assertEquals("outerWatchNestedLambdaTest", changeTarget.outerWatchNestedLambdaTest());

        OuterWatchResult result = (OuterWatchResult) swapResult.getData();
        // JDK 8 names the inner nested lambda lambda$null$N, JDK 17 uses
        // lambda$<method>$N; both must map to a readable [lambda$N] display.
        Assertions.assertTrue(result.getInspectedCalls().stream()
                .map(OuterWatchResult.InspectedCall::getOuterDisplay)
                .anyMatch(display -> display != null
                        && display.matches("w\\.core\\.ChangeTarget#[^\\[\\]]+\\[lambda\\$\\d+\\]")));
    }

    @Test
    public void outerWatchShouldFailWhenNoMatchingInnerCall() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.ChangeTarget#outerWatchLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#noSuchMethod");
        msg.setIncludeNested(true);

        SwapResult result = swapper.swap(msg);
        Assertions.assertFalse(result.isSuccess());
        Assertions.assertTrue(String.valueOf(result.getMessage()).contains("nothing was instrumented"));
    }

    @Test
    public void outerWatchResultShouldReportEnhancedCallSites() {
        OuterWatchMessage msg = new OuterWatchMessage();
        msg.setSignature("w.core.ChangeTarget#outerWatchLambdaTest");
        msg.setInnerSignature("w.core.ChangeTarget#hello");
        msg.setIncludeNested(true);

        SwapResult result = swapper.swap(msg);
        Assertions.assertTrue(result.isSuccess());
        OuterWatchResult data = (OuterWatchResult) result.getData();
        Assertions.assertNotNull(data);
        Assertions.assertFalse(data.getInspectedCalls().isEmpty());
        OuterWatchResult.InspectedCall call = data.getInspectedCalls().get(0);
        Assertions.assertTrue(call.getLine() > 0);
        Assertions.assertTrue(call.getInnerSignature().contains("#hello"));
    }

    @Test
    public void duplicateOuterWatchShouldKeepEachLogId() {
        String firstLogId = "outer-watch-dup-first-" + System.nanoTime();
        String secondLogId = "outer-watch-dup-second-" + System.nanoTime();
        long since = System.currentTimeMillis();

        OuterWatchMessage first = new OuterWatchMessage();
        first.setId(firstLogId);
        first.setSignature("w.core.WatchTarget#subMethodCall");
        first.setInnerSignature("w.core.WatchTarget#getAge");
        Assertions.assertTrue(swapper.swap(first).isSuccess());

        OuterWatchMessage second = new OuterWatchMessage();
        second.setId(secondLogId);
        second.setSignature("w.core.WatchTarget#subMethodCall");
        second.setInnerSignature("w.core.WatchTarget#getAge");
        Assertions.assertTrue(swapper.swap(second).isSuccess());

        try {
            target.subMethodCall();
        } catch (Exception ignored) {
        }

        Assertions.assertFalse(Global.readLogs(firstLogId, since, 20, 0).isEmpty());
        Assertions.assertFalse(Global.readLogs(secondLogId, since, 20, 0).isEmpty());
    }
}
