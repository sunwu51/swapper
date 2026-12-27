package w.core;

import net.bytebuddy.agent.ByteBuddyAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import w.Global;
import w.core.model.SwapResult;
import w.core.model.TraceTransformer;
import w.core.diagnostic.DiagnosticRuntime;
import w.util.RequestUtils;
import w.web.message.WatchMessage;
import w.web.message.OuterWatchMessage;
import w.web.message.TraceMessage;
import w.web.message.DecompileMessage;

import java.lang.instrument.Instrumentation;
import java.lang.instrument.ClassFileTransformer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarFile;

class WatchClassLoaderIntegrationTest {
    private static Instrumentation instrumentation;

    @BeforeAll
    static void installAgent() {
        instrumentation = ByteBuddyAgent.install();
        Global.instrumentation = instrumentation;
        try {
            BootstrapBridgeInstaller.install(instrumentation);
            DiagnosticRuntime.initialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        System.setProperty("maxHit", "100");
    }

    @AfterEach
    void reset() {
        Global.reset();
    }

    @Test
    void extractedBootstrapJarContainsOnlyBridgeApi() throws Exception {
        try (JarFile jar = new JarFile(BootstrapBridgeInstaller.getBridgeJar())) {
            Assertions.assertNotNull(jar.getEntry("w/bridge/DiagnosticBridge.class"));
            Assertions.assertNotNull(jar.getEntry("w/bridge/DiagnosticListener.class"));
            Assertions.assertEquals(2, jar.size());
        }
        Assertions.assertNull(Class.forName("w.bridge.DiagnosticBridge", false, null).getClassLoader());
    }

    @Test
    void nullParentDuplicateClassRequiresHashAndOnlyTransformsSelectedLoader() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> first = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        Class<?> second = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        Object firstTarget = first.newInstance();
        Object secondTarget = second.newInstance();
        Global.fillLoadedClasses();

        WatchMessage ambiguous = message("loader-ambiguous");
        SwapResult ambiguousResult = Swapper.getInstance().swap(ambiguous);
        Assertions.assertFalse(ambiguousResult.isSuccess());
        Assertions.assertTrue(ambiguousResult.getMessage().contains("classLoaderHash is required"));
        Assertions.assertTrue(ambiguousResult.getMessage().contains("Candidates:"));
        Assertions.assertTrue(ambiguousResult.getMessage().contains(
                ClassTargetResolver.identityHash(first.getClassLoader())));
        Assertions.assertTrue(ambiguousResult.getMessage().contains(
                ClassTargetResolver.identityHash(second.getClassLoader())));
        Assertions.assertTrue(ambiguousResult.getCandidates().size() >= 2);

        String traceId = "loader-exact-" + System.nanoTime();
        WatchMessage exact = message(traceId);
        exact.setClassLoaderHash(ClassTargetResolver.identityHash(first.getClassLoader()));
        SwapResult installed = Swapper.getInstance().swap(exact);
        Assertions.assertTrue(installed.isSuccess(), installed.getMessage());
        Assertions.assertEquals(1, installed.getApplyResults().size());
        Assertions.assertTrue(installed.getApplyResults().get(0).getClassLoader()
                .contains(first.getClassLoader().toString()));

        Method secondEcho = second.getMethod("echo", String.class);
        Assertions.assertEquals("echo:second", secondEcho.invoke(secondTarget, "second"));
        Assertions.assertTrue(Global.readLogs(traceId, 0, 100, 0).isEmpty());

        Method firstEcho = first.getMethod("echo", String.class);
        Assertions.assertEquals("echo:first", firstEcho.invoke(firstTarget, "first"));
        List<Map<String, Object>> logs = Global.readLogs(traceId, 0, 100, 0);
        Assertions.assertEquals(1, logs.size());
        Assertions.assertTrue(String.valueOf(logs.get(0).get("content")).contains("req:[first]"));
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void kotlinUsesSelectedIsolatedLoaderAndRestoresCallerContext() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        ClassLoader loader = new TestLoaders.NullParentLoader(bytes);
        Class<?> type = loader.loadClass("w.core.LoaderWatchTarget");
        Object target = type.newInstance();
        ClassLoader caller = Thread.currentThread().getContextClassLoader();
        WatchMessage watch = message("kotlin-isolated-" + System.nanoTime());
        watch.setClassLoaderHash(ClassTargetResolver.identityHash(loader));
        watch.setEngine("kotlin");
        watch.setScriptOnly(true);
        watch.setScript("check(target?.javaClass === classLoader?.loadClass(\"w.core.LoaderWatchTarget\"))\n"
                + "Thread.currentThread().contextClassLoader = classLoader\n"
                + "listOf(args.first(), result).joinToString(\"|\")");
        SwapResult installed = Swapper.getInstance().swap(watch);
        Assertions.assertTrue(installed.isSuccess(), installed.getMessage());
        Assertions.assertEquals("echo:ok", type.getMethod("echo", String.class).invoke(target, "ok"));
        Assertions.assertSame(caller, Thread.currentThread().getContextClassLoader());
        Assertions.assertTrue(Global.readLogs(watch.getId(), 0, 100, 0).stream()
                .anyMatch(log -> "ok|echo:ok".equals(log.get("content"))));
    }

    @Test
    void nonWatchOperationAlsoRequiresHashForDuplicateClassNames() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");

        DecompileMessage message = new DecompileMessage();
        message.setClassName("w.core.LoaderWatchTarget");
        SwapResult result = Swapper.getInstance().swap(message);

        Assertions.assertFalse(result.isSuccess());
        Assertions.assertTrue(result.getMessage().contains("classLoaderHash is required"));
        Assertions.assertTrue(result.getCandidates().size() >= 2);
    }

    @Test
    void outerWatchUsesBootstrapBridgeInNullParentLoader() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes)
                .loadClass("w.core.LoaderWatchTarget");
        Object target = targetClass.newInstance();
        String traceId = "loader-outer-" + System.nanoTime();
        OuterWatchMessage message = new OuterWatchMessage();
        message.setId(traceId);
        message.setSignature("w.core.LoaderWatchTarget#callEcho");
        message.setInnerSignature("w.core.LoaderWatchTarget#echo");
        message.setClassLoaderHash(ClassTargetResolver.identityHash(targetClass.getClassLoader()));

        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        Assertions.assertEquals("echo:outer",
                targetClass.getMethod("callEcho", String.class).invoke(target, "outer"));
        Assertions.assertTrue(Global.readLogs(traceId, 0, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("LoaderWatchTarget#echo")));
    }

    @Test
    void traceUsesBootstrapBridgeInNullParentLoader() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes)
                .loadClass("w.core.LoaderWatchTarget");
        Object target = targetClass.newInstance();
        String traceId = "loader-trace-" + System.nanoTime();
        TraceMessage message = new TraceMessage();
        message.setId(traceId);
        message.setSignature("w.core.LoaderWatchTarget#callEcho");
        message.setClassLoaderHash(ClassTargetResolver.identityHash(targetClass.getClassLoader()));

        Assertions.assertTrue(Swapper.getInstance().swap(message).isSuccess());
        Assertions.assertEquals("echo:trace",
                targetClass.getMethod("callEcho", String.class).invoke(target, "trace"));
        Assertions.assertTrue(Global.readLogs(traceId, 0, 20, 0).stream()
                .map(log -> String.valueOf(log.get("content")))
                .anyMatch(content -> content.contains("LoaderWatchTarget#callEcho")));
    }

    @Test
    void concurrentStaticWatchSurvivesUnloadingWhileScriptsRun() throws Exception {
        Class<?> type = new TestLoaders.NullParentLoader(TestLoaders.classBytes("w/core/LoaderWatchTarget.class"))
                .loadClass("w.core.LoaderWatchTarget");
        Method echo = type.getMethod("concurrentEcho", String.class, CountDownLatch.class, CountDownLatch.class);
        WatchMessage watch = message("groovy-concurrent");
        watch.setClassLoaderHash(ClassTargetResolver.identityHash(type.getClassLoader()));
        watch.setSignature("w.core.LoaderWatchTarget#concurrentEcho");
        watch.setScriptOnly(true);
        watch.setGroovy("assert target == null; saved = args[0]; args[1].countDown(); "
                + "assert args[2].await(10, java.util.concurrent.TimeUnit.SECONDS); return saved + ':' + result");
        SwapResult installed = Swapper.getInstance().swap(watch);
        Assertions.assertTrue(installed.isSuccess(), installed.getMessage());
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Object> a = pool.submit(() -> echo.invoke(null, "a", entered, release));
            java.util.concurrent.Future<Object> b = pool.submit(() -> echo.invoke(null, "b", entered, release));
            Assertions.assertTrue(entered.await(10, TimeUnit.SECONDS));
            Global.deleteTransformer(installed.getTransformerId());
            Assertions.assertFalse(DiagnosticRuntime.isRegistered(installed.getTransformerId().toString()));
            release.countDown();
            Assertions.assertEquals("a", a.get(10, TimeUnit.SECONDS));
            Assertions.assertEquals("b", b.get(10, TimeUnit.SECONDS));
            List<Map<String, Object>> logs = Global.readLogs(watch.getId(), 0, 20, 0);
            for (String value : new String[]{"a:a", "b:b"}) {
                Assertions.assertTrue(logs.stream().anyMatch(log ->
                        value.equals(log.get("content"))));
            }
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void groovyWatchesShareCallSiteButNotBindingsAndSuppressReentry() throws Exception {
        Class<?> type = new TestLoaders.NullParentLoader(TestLoaders.classBytes("w/core/LoaderWatchTarget.class"))
                .loadClass("w.core.LoaderWatchTarget");
        Object target = type.newInstance();
        String hash = ClassTargetResolver.identityHash(type.getClassLoader());
        WatchMessage first = message("groovy-first");
        first.setClassLoaderHash(hash);
        first.setGroovy("if (args[0] == 'hide') return skip(); saved = target.echo('nested'); return saved");
        first.setScriptOnly(true);
        WatchMessage second = message("groovy-second");
        second.setClassLoaderHash(hash);
        second.setPrintFormat(2);
        second.setGroovy("assert !binding.hasVariable('saved'); return result");
        Assertions.assertTrue(Swapper.getInstance().swap(first).isSuccess());
        Assertions.assertTrue(Swapper.getInstance().swap(second).isSuccess());
        Method echo = type.getMethod("echo", String.class);
        Assertions.assertEquals("echo:show", echo.invoke(target, "show"));
        Assertions.assertEquals("echo:hide", echo.invoke(target, "hide"));
        List<Map<String, Object>> logs = Global.readLogs(first.getId(), 0, 20, 0);
        Assertions.assertEquals(1, logs.size());
        Assertions.assertEquals("echo:nested", logs.get(0).get("content"));
        logs = Global.readLogs(second.getId(), 0, 20, 0);
        Assertions.assertEquals(2, logs.size());
        Assertions.assertTrue(logs.stream().allMatch(log -> log.get("content").toString().contains("groovy:echo:")));
    }

    @Test
    void scriptOnlyPrintsTextVerbatimAndFormatsObjects() throws Exception {
        Class<?> type = new TestLoaders.NullParentLoader(TestLoaders.classBytes("w/core/LoaderWatchTarget.class"))
                .loadClass("w.core.LoaderWatchTarget");
        Object target = type.newInstance();
        Method echo = type.getMethod("echo", String.class);
        for (int format : new int[]{1, 2}) {
            WatchMessage watch = message("groovy-output-" + format);
            watch.setClassLoaderHash(ClassTargetResolver.identityHash(type.getClassLoader()));
            watch.setScriptOnly(true);
            watch.setPrintFormat(format);
            watch.setGroovy("if (args[0] == 'map') return [id:42]; "
                    + "if (args[0] == 'null') return null; "
                    + "if (args[0] == 'text') return 'a\"b\\nc'; return \"value=$result\"");
            SwapResult installed = Swapper.getInstance().swap(watch);
            Assertions.assertTrue(installed.isSuccess(), installed.getMessage());
            for (String arg : new String[]{"text", "interpolation", "map", "null"}) {
                echo.invoke(target, arg);
            }
            List<Map<String, Object>> logs = Global.readLogs(watch.getId(), 0, 20, 0);
            Assertions.assertEquals(4, logs.size());
            Assertions.assertEquals("a\"b\nc", logs.get(0).get("content"));
            Assertions.assertEquals("value=echo:interpolation", logs.get(1).get("content"));
            Assertions.assertEquals(format == 1 ? "{id=42}" : Global.toJson(java.util.Collections.singletonMap("id", 42), 3),
                    logs.get(2).get("content"));
            Assertions.assertEquals("null", logs.get(3).get("content"));
            Global.deleteTransformer(installed.getTransformerId());
        }
    }

    @Test
    void groovyFailuresDoNotReplaceApplicationExceptions() throws Exception {
        Class<?> type = new TestLoaders.NullParentLoader(TestLoaders.classBytes("w/core/LoaderWatchTarget.class"))
                .loadClass("w.core.LoaderWatchTarget");
        Object target = type.newInstance();
        WatchMessage watch = message("groovy-throw");
        watch.setSignature("w.core.LoaderWatchTarget#fail");
        watch.setClassLoaderHash(ClassTargetResolver.identityHash(type.getClassLoader()));
        watch.setGroovy("if (");
        Assertions.assertFalse(Swapper.getInstance().swap(watch).isSuccess());
        watch.setScriptOnly(true);
        watch.setGroovy("throw new RuntimeException('script saw ' + error.message)");
        Assertions.assertTrue(Swapper.getInstance().swap(watch).isSuccess());
        InvocationTargetException thrown = Assertions.assertThrows(InvocationTargetException.class,
                () -> type.getMethod("fail", String.class).invoke(target, "original"));
        Assertions.assertEquals("original", thrown.getCause().getMessage());
        Assertions.assertTrue(Global.readLogs(watch.getId(), 0, 20, 0).stream()
                .anyMatch(log -> log.get("content").toString().startsWith("groovy error: java.lang.RuntimeException: script saw original")));
    }

    @Test
    void jsonFailureAndNestedCallsPreserveResultAndClearTraceContext() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        Object target = targetClass.newInstance();
        String hash = ClassTargetResolver.identityHash(targetClass.getClassLoader());

        WatchMessage json = message("loader-json-" + System.nanoTime());
        json.setSignature("w.core.LoaderWatchTarget#badJson");
        json.setClassLoaderHash(hash);
        json.setPrintFormat(2);
        Assertions.assertTrue(Swapper.getInstance().swap(json).isSuccess());
        Assertions.assertSame(target, targetClass.getMethod("badJson").invoke(target));
        Global.reset();

        WatchMessage nested = message("loader-nested-" + System.nanoTime());
        nested.setSignature("w.core.LoaderWatchTarget#recurse");
        nested.setClassLoaderHash(hash);
        Assertions.assertTrue(Swapper.getInstance().swap(nested).isSuccess());
        Assertions.assertEquals(4, targetClass.getMethod("recurse", int.class).invoke(target, 4));
        Assertions.assertNull(RequestUtils.getCurTraceId());
    }

    @Test
    void concurrentResetKeepsActiveTokenSnapshotAndCleansContext() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        Object target = targetClass.newInstance();
        WatchMessage message = message("loader-reset-" + System.nanoTime());
        message.setSignature("w.core.LoaderWatchTarget#waitOn");
        message.setGroovy("return args[0].getCount()");
        message.setClassLoaderHash(ClassTargetResolver.identityHash(targetClass.getClassLoader()));
        SwapResult installed = Swapper.getInstance().swap(message);
        Assertions.assertTrue(installed.isSuccess());
        UUID transformerId = installed.getTransformerId();

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Object> result = new AtomicReference<>();
        AtomicReference<String> remainingTrace = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                result.set(targetClass.getMethod("waitOn", CountDownLatch.class, CountDownLatch.class)
                        .invoke(target, entered, release));
            } catch (Throwable e) {
                failure.set(e);
            } finally {
                remainingTrace.set(RequestUtils.getCurTraceId());
            }
        });
        worker.start();
        Assertions.assertTrue(entered.await(5, TimeUnit.SECONDS));
        Global.reset();
        Assertions.assertFalse(DiagnosticRuntime.isRegistered(transformerId.toString()));
        release.countDown();
        worker.join(5000);

        Assertions.assertFalse(worker.isAlive());
        Assertions.assertNull(failure.get());
        Assertions.assertEquals("released", result.get());
        Assertions.assertNull(remainingTrace.get());
    }

    @Test
    void concurrentResetKeepsTraceTokenSnapshotAndCleansContext() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        Object target = targetClass.newInstance();
        TraceMessage message = new TraceMessage();
        message.setId("loader-trace-reset-" + System.nanoTime());
        message.setSignature("w.core.LoaderWatchTarget#waitThenRecurse");
        message.setClassLoaderHash(ClassTargetResolver.identityHash(targetClass.getClassLoader()));
        SwapResult installed = Swapper.getInstance().swap(message);
        Assertions.assertTrue(installed.isSuccess(), installed.getMessage());
        String transformerId = installed.getTransformerId().toString();

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Boolean> traceContextRemaining = new AtomicReference<>();
        AtomicReference<Object> result = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                result.set(targetClass.getMethod("waitThenRecurse", CountDownLatch.class,
                                CountDownLatch.class, int.class)
                        .invoke(target, entered, release, 3));
            } catch (Throwable e) {
                failure.set(e);
            } finally {
                traceContextRemaining.set(TraceTransformer.traceCtx.get().containsKey(transformerId));
            }
        });
        worker.start();
        Assertions.assertTrue(entered.await(5, TimeUnit.SECONDS));
        Global.reset();
        Assertions.assertFalse(DiagnosticRuntime.isRegistered(transformerId));
        release.countDown();
        worker.join(5000);

        Assertions.assertFalse(worker.isAlive());
        Assertions.assertNull(failure.get());
        Assertions.assertEquals(3, result.get());
        Assertions.assertEquals(Boolean.FALSE, traceContextRemaining.get());
    }

    @Test
    void maxHitAutomaticallyUnregistersWatch() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        Object target = targetClass.newInstance();
        WatchMessage message = message("loader-max-hit-" + System.nanoTime());
        message.setClassLoaderHash(ClassTargetResolver.identityHash(targetClass.getClassLoader()));
        SwapResult installed = Swapper.getInstance().swap(message);
        Assertions.assertTrue(installed.isSuccess());
        System.setProperty("maxHit", "1");
        try {
            Assertions.assertEquals("echo:one",
                    targetClass.getMethod("echo", String.class).invoke(target, "one"));
            Assertions.assertFalse(DiagnosticRuntime.isRegistered(installed.getTransformerId().toString()));
            Assertions.assertNull(RequestUtils.getCurTraceId());
        } finally {
            System.setProperty("maxHit", "100");
        }
    }

    @Test
    void deleteRetransformsAppliedClassWhenLoadedClassCacheIsStale() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        Class<?> targetClass = new TestLoaders.NullParentLoader(bytes).loadClass("w.core.LoaderWatchTarget");
        WatchMessage message = message("loader-delete-" + System.nanoTime());
        message.setClassLoaderHash(ClassTargetResolver.identityHash(targetClass.getClassLoader()));
        SwapResult installed = Swapper.getInstance().swap(message);
        Assertions.assertTrue(installed.isSuccess());

        java.util.Set<Class<?>> cached = Global.allLoadedClasses.get(targetClass.getName());
        if (cached != null) {
            cached.remove(targetClass);
        }
        AtomicInteger retransforms = new AtomicInteger();
        ClassFileTransformer observer = new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                                    ProtectionDomain protectionDomain, byte[] classfileBuffer) {
                if (classBeingRedefined == targetClass) {
                    retransforms.incrementAndGet();
                }
                return null;
            }
        };
        instrumentation.addTransformer(observer, true);
        try {
            Global.deleteTransformer(installed.getTransformerId());
            Assertions.assertTrue(retransforms.get() > 0);
        } finally {
            instrumentation.removeTransformer(observer);
        }
    }

    private WatchMessage message(String traceId) {
        WatchMessage message = new WatchMessage();
        message.setId(traceId);
        message.setSignature("w.core.LoaderWatchTarget#echo");
        return message;
    }
}
