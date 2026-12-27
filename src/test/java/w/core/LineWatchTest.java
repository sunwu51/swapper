package w.core;

import net.bytebuddy.ByteBuddy;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.matcher.ElementMatchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import w.Global;
import w.core.diagnostic.DiagnosticRuntime;
import w.core.model.DecompileResult;
import w.core.model.LineWatchTransformer;
import w.core.model.SwapResult;
import w.web.message.DecompileMessage;
import w.web.message.LineWatchMessage;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.lang.instrument.Instrumentation;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

class LineWatchTest {
    private final LineTarget target = new LineTarget();

    @BeforeAll
    static void setUp() throws Exception {
        Instrumentation instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        BootstrapBridgeInstaller.install(instrumentation);
        DiagnosticRuntime.initialize();
        new LineTarget();
        Global.fillLoadedClasses();
    }

    @AfterEach
    void reset() {
        Global.reset();
    }

    @Test
    void branchLocalsAndDelete() throws Exception {
        LineWatchMessage request = at("branch", "marker");
        SwapResult installed = install(request);
        Assertions.assertEquals(0, target.branch(-1));
        Assertions.assertTrue(logs(request).isEmpty());
        Assertions.assertEquals(8, target.branch(3));
        String hit = logs(request).get(0);
        Assertions.assertTrue(hit.contains("this=w.core.LineTarget@") && hit.contains("n=3")
                && hit.contains("wide=6") && hit.contains("fraction=2.0") && !hit.contains("result="), hit);
        Global.deleteTransformer(installed.getTransformerId());
        Assertions.assertEquals(8, target.branch(3));
        Assertions.assertEquals(1, logs(request).size());
    }

    @Test
    void loopStopsEvenInActiveFrame() throws Exception {
        LineWatchMessage request = at("loop", "marker");
        request.setMaxHit(2);
        install(request);
        Assertions.assertEquals(45, target.loop(10));
        Assertions.assertEquals(2, logs(request).size());
        Assertions.assertTrue(logs(request).get(1).contains("i=1"));
        Assertions.assertEquals(45, target.loop(10));
        Assertions.assertEquals(2, logs(request).size());
    }

    @Test
    void concurrentLimit() throws Exception {
        LineWatchMessage request = at("loop", "marker");
        request.setMaxHit(5);
        install(request);
        IntStream.range(0, 50).parallel().forEach(i -> Assertions.assertEquals(45, target.loop(10)));
        Assertions.assertEquals(5, logs(request).size());
    }

    @Test
    void descriptorSeparatesOverloadsSharingOneLine() throws Exception {
        LineWatchMessage request = at("overload", "marker");
        request.setDescriptor("(I)I");
        install(request);
        Assertions.assertEquals(1, target.overload(1L));
        Assertions.assertTrue(logs(request).isEmpty());
        Assertions.assertEquals(2, target.overload(2));
        Assertions.assertEquals(1, logs(request).size());
    }

    @Test
    void lineAloneSelectsTheMethodAndOverloadsSharingIt() throws Exception {
        LineWatchMessage branch = at("branch", "marker");
        branch.setDescriptor(null);
        install(branch);
        target.branch(3);
        String hit = logs(branch).get(0);
        Assertions.assertTrue(hit.contains("#branch:" + branch.getLine()) && hit.contains("n=3"), hit);
        LineWatchMessage shared = at("overload", "marker");
        shared.setDescriptor("");
        install(shared);
        target.overload(1L);
        target.overload(2);
        Assertions.assertEquals(2, logs(shared).size());
        // Same name, different lines: only the overload containing the line is instrumented.
        LineWatchMessage separate = at("separate", "marker");
        separate.setDescriptor(null);
        install(separate);
        target.separate("skipped");
        Assertions.assertTrue(logs(separate).isEmpty());
        target.separate(4);
        Assertions.assertTrue(logs(separate).get(0).contains("n=4"), logs(separate).toString());
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void kotlinBindsOnlyLineValuesAndRejectsBadScriptsBeforeInstall() throws Exception {
        LineWatchMessage request = at("branch", "marker");
        request.setEngine("kotlin");
        request.setScript("result");
        SwapResult failed = Swapper.getInstance().swap(request);
        Assertions.assertFalse(failed.isSuccess());
        Assertions.assertTrue(failed.getMessage().contains("script:1:"), failed.getMessage());
        Assertions.assertTrue(failed.getMessage().contains("result"), failed.getMessage());
        request.setLibraries(java.util.Collections.singletonMap("math", "fun add(n: Int, wide: Long) = n + wide"));
        request.setScript("val sum = add(locals[\"n\"] as Int, locals[\"wide\"] as Long)\n"
                + "\"$line:$sum:\" + target?.javaClass?.simpleName");
        install(request);
        Assertions.assertEquals(8, target.branch(3));
        Assertions.assertTrue(rawLogs(request).contains(request.getLine() + ":9:LineTarget"), rawLogs(request).toString());
    }

    @Test
    void groovyReplacesOrSkipsTheHit() throws Exception {
        LineWatchMessage text = at("branch", "marker");
        text.setGroovy("target.branch(5); return \"${line}:${locals.n + locals.wide}:${target.class.simpleName}:${mdc.size()}\"");
        install(text);
        target.branch(3);
        Assertions.assertTrue(logs(text).isEmpty(), "the script output replaces the variables");
        String expected = text.getLine() + ":9:LineTarget:0";
        Assertions.assertEquals(1, rawLogs(text).stream().filter(s -> s.endsWith(":LineTarget:0")).count(),
                "a hit caused by the script itself is not logged");
        Assertions.assertTrue(rawLogs(text).contains(expected), rawLogs(text).toString());

        LineWatchMessage only = at("loop", "marker");
        only.setPrintFormat(2);
        only.setMaxHit(3);
        only.setGroovy("if (locals.i == 0) return skip(); return [i: locals.i, sum: locals.sum]");
        install(only);
        target.loop(10);
        Assertions.assertTrue(logs(only).isEmpty());
        List<String> raw = rawLogs(only).stream().map(s -> s.replaceAll("\\s", "")).collect(Collectors.toList());
        Assertions.assertTrue(raw.contains("{\"i\":1,\"sum\":0}") && raw.contains("{\"i\":2,\"sum\":1}"), raw.toString());
        Assertions.assertTrue(raw.contains("{\"i\":3,\"sum\":3}"), raw.toString());
        Assertions.assertEquals(3, raw.stream().filter(s -> s.startsWith("{")).count(), "skip() preserves the quota");
    }

    @Test
    void groovyFailuresStayInTheLogAndBadScriptsAreNotInstalled() throws Exception {
        LineWatchMessage request = at("branch", "marker");
        request.setGroovy("return result");
        install(request);
        Assertions.assertEquals(8, target.branch(3));
        Assertions.assertTrue(rawLogs(request).stream()
                .anyMatch(s -> s.startsWith("groovy error: ") && s.contains("result")), rawLogs(request).toString());
        LineWatchMessage broken = at("branch", "marker");
        broken.setGroovy("if (");
        Assertions.assertFalse(Swapper.getInstance().swap(broken).isSuccess());
        LineWatchMessage blank = at("branch", "marker");
        blank.setGroovy(" ");
        install(blank);
        target.branch(3);
        Assertions.assertTrue(logs(blank).get(0).contains("n=3"), "a blank script keeps the default output");
    }

    @Test
    void jsonMatchesWatchForNestedValues() throws Exception {
        LineWatchMessage request = at("snapshot", "marker");
        request.setPrintFormat(2);
        install(request);
        Object[] data = {new Item(), java.util.Collections.singletonMap("k", 1), Thread.State.NEW,
                new java.math.BigDecimal("12.5"), "a\nb"};
        target.snapshot(null, data);
        String hit = logs(request).get(0);
        String body = hit.substring(hit.indexOf(" {") + 1);
        Assertions.assertTrue(body.startsWith("{\n\t\"this\":\"w.core.LineTarget@"), hit);
        com.alibaba.fastjson2.JSONObject json = com.alibaba.fastjson2.JSON.parseObject(body);
        Assertions.assertTrue(json.containsKey("missing") && json.get("missing") == null, hit);
        Assertions.assertEquals(com.alibaba.fastjson2.JSON.parse(
                "[{\"id\":7,\"tags\":[\"x\",\"y\"]},{\"k\":1},\"NEW\",12.5,\"a\\nb\"]"), json.get("data"), hit);
        Assertions.assertFalse(hit.contains("@id"), hit);
    }

    @Test
    void cyclesAndFailingToStringStayContained() throws Exception {
        LineWatchMessage request = at("snapshot", "marker");
        request.setPrintFormat(2);
        install(request);
        Object[] cycle = new Object[2];
        java.util.Arrays.fill(cycle, cycle);
        target.snapshot("ok", cycle);
        Assertions.assertTrue(logs(request).get(0).contains("\"missing\":\"ok\""), logs(request).toString());
        LineWatchMessage text = at("snapshot", "marker");
        install(text);
        target.snapshot(new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("boom");
            }
        }, null);
        String hit = logs(text).get(0);
        Assertions.assertTrue(hit.contains("missing=render error: IllegalStateException: boom, data=null"), hit);
    }

    public static class Parent {
        public int getId() {
            return 7;
        }
    }

    public static class Item extends Parent {
        public List<String> getTags() {
            return java.util.Arrays.asList("x", "y");
        }
    }

    @Test
    void finallyCopiesPreserveReturnAndThrow() throws Exception {
        LineWatchMessage request = at("cleanup", "marker");
        install(request);
        Assertions.assertEquals(7, target.cleanup(false));
        Assertions.assertThrows(IllegalArgumentException.class, () -> target.cleanup(true));
        Assertions.assertEquals(2, logs(request).size());
    }

    @Test
    void lambdaAndNonEmptyStack() throws Exception {
        LineWatchMessage lambda = at("lambda$", "marker");
        install(lambda);
        target.lambda(23).run();
        Assertions.assertTrue(logs(lambda).get(0).contains("n=23"));
        LineWatchMessage chain = at("chain", "toUpperCase");
        chain.setPrintFormat(2);
        install(chain);
        Assertions.assertEquals("AB", target.chain(" ab "));
        Assertions.assertTrue(logs(chain).get(0).contains("\"value\":\" ab \""), logs(chain).toString());
    }

    @Test
    void actualAdviceAndInspectionPreserveOriginalLines() throws Exception {
        byte[] enhanced = new ByteBuddy().redefine(LineTarget.class)
                .visit(Advice.to(Entry.class).on(ElementMatchers.named("single"))).make().getBytes();
        ClassFileTransformer agent = new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> type, ProtectionDomain domain, byte[] bytes) {
                return type == LineTarget.class ? enhanced : null;
            }
        };
        Global.instrumentation.addTransformer(agent, true);
        try {
            LineWatchMessage request = at("single", "marker");
            DecompileMessage inspect = new DecompileMessage();
            inspect.setClassName(LineTarget.class.getName());
            SwapResult result = Swapper.getInstance().swap(inspect);
            Assertions.assertTrue(result.isSuccess(), result.getMessage());
            DecompileResult data = (DecompileResult) result.getData();
            Assertions.assertTrue(data.getSourceLines().stream().anyMatch(group ->
                    group.getMethod().equals("single") && group.getDescriptor().equals("(I)I")
                            && group.getOriginalLine() == request.getLine() && group.getDecompiledLines().size() >= 2),
                    data.toString());
            Assertions.assertEquals(request.getLine(), target.single(12));
            install(request);
            Assertions.assertEquals(request.getLine(), target.single(12));
            Assertions.assertTrue(logs(request).get(0).contains("n=12"), logs(request).toString());
        } finally {
            Global.reset();
            Global.instrumentation.removeTransformer(agent);
            Global.instrumentation.retransformClasses(LineTarget.class);
        }
    }

    public static class Entry {
        @Advice.OnMethodEnter
        public static void enter() {
            LineTarget.touch();
        }
    }

    @Test
    void missingDebugAndInvalidTargets() throws Exception {
        LineWatchMessage request = at("branch", "marker");
        ClassNode node = new ClassNode();
        new ClassReader(LineTarget.class.getName()).accept(node, 0);
        node.methods.forEach(m -> m.localVariables.clear());
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        Assertions.assertTrue(Assertions.assertThrows(IllegalArgumentException.class,
                () -> new LineWatchTransformer(request).transform(writer.toByteArray()))
                .getMessage().contains("LocalVariableTable"));
        ClassWriter stripped = new ClassWriter(0);
        new ClassReader(LineTarget.class.getName()).accept(stripped, ClassReader.SKIP_DEBUG);
        Assertions.assertTrue(Assertions.assertThrows(IllegalArgumentException.class,
                () -> new LineWatchTransformer(request).transform(stripped.toByteArray()))
                .getMessage().contains("LineNumberTable"));
        request.setLine(65535);
        Assertions.assertTrue(Swapper.getInstance().swap(request).getMessage().contains("Source line not found"));
        request.setDescriptor("()V");
        Assertions.assertTrue(Swapper.getInstance().swap(request).getMessage().contains("descriptor not found"));
    }

    private SwapResult install(LineWatchMessage request) {
        SwapResult result = Swapper.getInstance().swap(request);
        Assertions.assertTrue(result.isSuccess(), result.getMessage());
        return result;
    }

    private List<String> logs(LineWatchMessage request) {
        return rawLogs(request).stream().filter(s -> s.startsWith("LineWatch ")).collect(Collectors.toList());
    }

    private List<String> rawLogs(LineWatchMessage request) {
        return Global.readLogs(request.getId(), 0, 500, 0).stream()
                .map(log -> String.valueOf(log.get("content"))).collect(Collectors.toList());
    }

    private LineWatchMessage at(String prefix, String call) throws Exception {
        ClassNode node = new ClassNode();
        new ClassReader(LineTarget.class.getName()).accept(node, 0);
        for (MethodNode method : node.methods) {
            if (method.name.startsWith(prefix)) {
                int line = -1;
                for (AbstractInsnNode item : method.instructions) {
                    if (item instanceof LineNumberNode) {
                        line = ((LineNumberNode) item).line;
                    } else if (item instanceof MethodInsnNode && call.equals(((MethodInsnNode) item).name)) {
                        LineWatchMessage message = new LineWatchMessage();
                        message.setSignature(LineTarget.class.getName() + "#" + method.name);
                        message.setDescriptor(method.desc);
                        message.setLine(line);
                        return message;
                    }
                }
            }
        }
        throw new AssertionError(prefix);
    }
}

class LineTarget {
    static void touch() {}
    int separate(int n) {
        return marker(n);
    }
    int separate(String text) {
        return text.length();
    }
    static int marker(int n) {
        return n;
    }
    int single(int n) { return marker(new Throwable().getStackTrace()[0].getLineNumber()); }

    // Intentionally on the same line to verify descriptor filtering.
    int overload(long n) { return marker((int) n); } int overload(int n) { return marker(n); }

    void snapshot(Object missing, Object[] data) {
        marker(0);
    }

    int branch(int n) {
        if (n < 0) {
            return 0;
        }
        long wide = n * 2L;
        double fraction = 2;
        int result = marker((int) (wide + fraction));
        return result;
    }

    int loop(int count) {
        int sum = 0;
        for (int i = 0; i < count; i++) {
            sum += marker(i);
        }
        return sum;
    }

    int cleanup(boolean fail) {
        try {
            if (fail) {
                throw new IllegalArgumentException();
            }
            return 7;
        } finally {
            marker(0);
        }
    }

    Runnable lambda(int n) {
        return () -> marker(n);
    }

    String chain(String value) {
        return value.trim()
                .toUpperCase();
    }

    @Override
    public String toString() {
        throw new AssertionError("must not invoke business methods");
    }
}
