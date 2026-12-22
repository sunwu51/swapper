package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import w.Global;
import w.bridge.DiagnosticBridge;
import w.core.constant.Codes;
import w.core.model.DecompileResult;
import w.core.model.SwapResult;
import w.web.message.ChangeBodyMessage;
import w.web.message.ChangeResultMessage;
import w.web.message.DecompileMessage;

import java.util.Arrays;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

class GroovyChangeTest {
    public static class Target {
        public int calls;
        public long increment(long n) { calls++; return n + 1; }
        public long outer(long n) { return 10 + increment(n); }
        public static double twice(double n) { return n * 2; }
        public double staticCall(double n) { return twice(n); }
        public void touch() { calls++; }
        public void outerVoid() { touch(); }
        public String name() { return "before"; }
        public int fail() throws java.io.IOException { calls++; throw new java.io.IOException("original"); }
        public int outerFail() throws java.io.IOException { return fail(); }
        public int flaky() throws java.io.IOException {
            if (++calls == 1) { throw new java.io.IOException("first"); }
            return 7;
        }
        public int outerFlaky() throws java.io.IOException { return flaky(); }
        public long twoCalls() { return increment(1) + increment(2); }
        public int viaInterface(IntUnaryOperator op) { return op.applyAsInt(4); }
        public String nested() { return ((java.util.function.Supplier<String>) () -> name()).get(); }
    }

    private final Target target = new Target();

    @BeforeAll
    static void install() throws Exception {
        Global.instrumentation = ByteBuddyAgent.install();
        BootstrapBridgeInstaller.install(Global.instrumentation);
        Global.fillLoadedClasses();
    }

    @AfterEach
    void reset() {
        Global.reset();
    }

    private ChangeBodyMessage body(String name, String script, String... params) {
        ChangeBodyMessage msg = new ChangeBodyMessage();
        msg.setMode(Codes.CHANGE_MODE_GROOVY);
        msg.setClassName(Target.class.getName());
        msg.setMethod(name);
        msg.setParamTypes(Arrays.asList(params));
        msg.setBody(script);
        return msg;
    }

    private ChangeResultMessage result(String outer, String inner, String script, String... params) {
        ChangeResultMessage msg = new ChangeResultMessage();
        msg.setMode(Codes.CHANGE_MODE_GROOVY);
        msg.setClassName(Target.class.getName());
        msg.setMethod(outer);
        msg.setParamTypes(Arrays.asList(params));
        msg.setInnerClassName("*");
        msg.setInnerMethod(inner);
        msg.setBody(script);
        return msg;
    }

    private SwapResult apply(w.web.message.ClassTargetMessage msg) {
        SwapResult swap = Swapper.getInstance().swap(msg);
        assertTrue(swap.isSuccess(), swap.getMessage());
        return swap;
    }

    @Test
    void bodyUsesReceiverAndTypedArgumentsAndRestoresOnDelete() {
        SwapResult swap = apply(body("increment", "return args[0] * 3 + target.calls", "long"));
        assertEquals(12, target.increment(4));
        assertEquals(0, target.calls);
        Global.deleteTransformer(swap.getTransformerId());
        assertNull(DiagnosticBridge.replacement(swap.getTransformerId().toString()));
        assertEquals(5, target.increment(4));
        assertEquals(1, target.calls);
    }

    @Test
    void scriptClassIsNamedAfterTransformerId() {
        SwapResult swap = apply(body("name", "return this.class.name"));
        assertEquals("SwapperReplacement_" + swap.getTransformerId().toString().replace("-", ""), target.name());
    }

    @Test
    void libraryCannotBeUnloadedWhileAReplacementUsesIt() throws Exception {
        ClassLoader loader = Target.class.getClassLoader();
        GroovyLibraries.publish("inner", "def suffix() { '!' }", loader);
        GroovyLibraries.publish("outer", "def text() { 'patched' + inner.suffix() }", loader);
        SwapResult swap = apply(body("name", "return outer.text()"));
        try {
            assertEquals("patched!", target.name());
            for (String module : Arrays.asList("outer", "inner")) {
                String message = assertThrows(IllegalStateException.class, () -> GroovyLibraries.unload(module)).getMessage();
                assertTrue(message.contains(swap.getTransformerId().toString()), message);
            }
            assertEquals("patched!", target.name());
        } finally {
            Global.deleteTransformer(swap.getTransformerId());
            GroovyLibraries.unload("inner");
            GroovyLibraries.unload("outer");
        }
        assertEquals("before", target.name());
    }

    @Test
    void changeResultCallsLibraryFunctions() throws Exception {
        GroovyLibraries.publish("math", "def triple(n) { n * 3 }", Target.class.getClassLoader());
        try {
            apply(result("outer", "increment", "return math.triple(proceed())", "long"));
            assertEquals(25, target.outer(4));
        } finally {
            Global.reset();
            GroovyLibraries.unload("math");
        }
    }

    @Test
    void bodySupportsStaticVoidAndGString() {
        apply(body("twice", "assert target == null; return 7", "double"));
        assertEquals(7.0, Target.twice(4));
        apply(body("touch", "target.calls += 5"));
        target.touch();
        assertEquals(5, target.calls);
        apply(body("name", "return \"count=$target.calls\""));
        assertEquals("count=5", target.name());
    }

    @Test
    void bypassAndProceed() {
        SwapResult patch = apply(result("outer", "increment",
                "if (args[0] < 0) return 20; args[0] = 8L; return proceed() * 2", "long"));
        assertEquals(30, target.outer(-1));
        assertEquals(0, target.calls);
        assertEquals(28, target.outer(1));
        assertEquals(1, target.calls);
        Global.reset();
        assertNull(DiagnosticBridge.replacement(patch.getTransformerId().toString()));
        assertEquals(12, target.outer(1));
    }

    @Test
    void staticInterfaceAndVoidCalls() {
        apply(result("staticCall", "twice", "assert target == null; return proceed() + 1", "double"));
        assertEquals(5.0, target.staticCall(2));
        apply(result("viaInterface", "applyAsInt", "return proceed() + 3", IntUnaryOperator.class.getName()));
        assertEquals(11, target.viaInterface(n -> n * 2));
        apply(result("outerVoid", "touch", "proceed(); target.calls += 2"));
        target.outerVoid();
        assertEquals(3, target.calls);
    }

    @Test
    void validatesAndPropagatesScriptErrors() {
        assertFalse(Swapper.getInstance().swap(body("name", "if (")).isSuccess());
        assertEquals("before", target.name());
        apply(body("name", "throw new IllegalArgumentException('broken')"));
        assertEquals("broken", assertThrows(IllegalArgumentException.class, target::name).getMessage());
    }

    @Test
    void repeatedProceedUsesCurrentArguments() {
        apply(result("outer", "increment", "def first = proceed(); args[0] = 8L; return first + proceed()", "long"));
        assertEquals(21, target.outer(1));
        assertEquals(2, target.calls);
    }

    @Test
    void scriptCanExplicitlyRetryProceed() throws java.io.IOException {
        apply(result("outerFlaky", "flaky", "try { return proceed() } catch (java.io.IOException e) { return proceed() }"));
        assertEquals(7, target.outerFlaky());
        assertEquals(2, target.calls);
    }

    @Test
    void voidCallDiscardsExplicitScriptReturn() {
        apply(result("outerVoid", "touch", "return 123"));
        target.outerVoid();
        assertEquals(0, target.calls);
        Global.reset();
        apply(result("outerVoid", "touch", "assert proceed() == null; proceed(); return 123"));
        target.outerVoid();
        assertEquals(2, target.calls);
    }

    @Test
    void keepsOriginalExceptionAndNeverRetriesAutomatically() {
        apply(result("outerFail", "fail", "return proceed()"));
        assertEquals("original", assertThrows(java.io.IOException.class, target::outerFail).getMessage());
        assertEquals(1, target.calls);
    }

    @Test
    void independentProceedAndBindingPerSite() {
        apply(result("twoCalls", "increment", "assert !binding.hasVariable('saved'); saved = proceed(); return saved * 2"));
        assertEquals(10, target.twoCalls());
        assertEquals(2, target.calls);
    }

    @Test
    void isolatedLoaderNeedsOnlyBootstrapBridge() throws Exception {
        Class<?> type = new TestLoaders.NullParentLoader(TestLoaders.classBytes("w/core/LoaderWatchTarget.class"))
                .loadClass("w.core.LoaderWatchTarget");
        Object instance = type.newInstance();
        String hash = ClassTargetResolver.identityHash(type.getClassLoader());
        ChangeBodyMessage body = body("echo", "assert target.class == w.core.LoaderWatchTarget.class; "
                + "assert binding.hasVariable('ctx') && mdc.isEmpty(); return args[0].toUpperCase()", "java.lang.String");
        body.setClassName(type.getName());
        body.setClassLoaderHash(hash);
        apply(body);
        ChangeResultMessage result = result("callEcho", "echo", "return proceed() + '!'", "java.lang.String");
        result.setClassName(type.getName());
        result.setClassLoaderHash(hash);
        apply(result);
        assertEquals("HELLO!", type.getMethod("callEcho", String.class).invoke(instance, "hello"));
    }

    @Test
    void rejectsNullPrimitiveAndMissingCalls() {
        apply(body("increment", "return null", "long"));
        assertThrows(IllegalArgumentException.class, () -> target.increment(1));
        assertFalse(Swapper.getInstance().swap(result("outer", "absent", "return 1", "long")).isSuccess());
    }

    private String decompileScript(SwapResult patch) {
        DecompileMessage msg = new DecompileMessage();
        msg.setClassName("SwapperReplacement_" + patch.getTransformerId().toString().replace("-", ""));
        SwapResult decompiled = apply(msg);
        return ((DecompileResult) decompiled.getData()).getSource();
    }

    @Test
    void decompilesNewScriptOnFirstAttempt() {
        String source = decompileScript(apply(result("nested", "name", "return proceed() + 'hello'")));
        assertTrue(source.contains("\"hello\""), source);
    }

    @Test
    void decompilesNewScriptWithClosureOnFirstAttempt() {
        String source = decompileScript(apply(result("nested", "name",
                "return [proceed()].collect { it + 'inside' }.first()")));
        assertTrue(source.contains("\"inside\""), source);
    }

    @Test
    void nestedLambda() {
        apply(result("nested", "name", "return proceed().toUpperCase()"));
        assertEquals("BEFORE", target.nested());
        assertEquals("before", target.name());
    }
}
