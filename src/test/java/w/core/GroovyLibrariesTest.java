package w.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class GroovyLibrariesTest {
    private final ClassLoader loader = getClass().getClassLoader();
    private static final String NS = "helper";

    @AfterEach
    void unload() {
        for (Map<String,Object> item : GroovyLibraries.list(loader)) {
            if (NS.equals(item.get("namespace"))) GroovyLibraries.unload(NS);
        }
    }

    private GroovyLibraries.Field field(String id, String method) {
        GroovyLibraries.Field field = new GroovyLibraries.Field();
        field.id = NS + "." + id;
        field.method = method;
        return field;
    }

    @Test
    void validateDoesNotExecuteAndDraftRunDoesNotPublish() throws Throwable {
        String source = "throw new IllegalStateException('top-level must not run'); def add(a,b) { a+b }";
        Map<String,Object> validated = GroovyLibraries.validate(NS, source, Collections.emptyList(), loader);
        assertTrue(((List<?>)validated.get("methods")).contains("add"));
        assertEquals("5", GroovyLibraries.run(NS, source, Collections.emptyList(), "add", Arrays.asList(2,3), loader).get("value"));
        assertTrue(GroovyLibraries.list(loader).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> GroovyLibraries.validate(NS, source, Arrays.asList(field("bad", "add")), loader));
    }

    @Test
    void watchAndEvalUseFreshModuleBindingAndAtomicVersions() throws Throwable {
        WatchScript watch = WatchScript.compile("return helper.version() + args[0]", true, loader);
        GroovyLibraries.publish(NS, "def version() { 10 }", null, loader);
        assertEquals(12, watch.execute(null,new Object[]{2},null,null,0,null));
        assertEquals(10, GroovyBundle.eval("helper.version()",loader));
        GroovyLibraries.publish(NS, "def version() { 20 }", null, loader);
        assertEquals(22, watch.execute(null,new Object[]{2},null,null,0,null));
        assertEquals(20, GroovyBundle.eval("helper.version()",loader));
        assertThrows(Exception.class, () -> GroovyLibraries.publish(NS, "def version( {", null, loader));
        assertEquals(22, watch.execute(null,new Object[]{2},null,null,0,null));
        GroovyLibraries.disable(NS);
        assertThrows(Throwable.class, () -> watch.execute(null,new Object[]{2},null,null,0,null));
        GroovyLibraries.enable(NS,loader);
        assertEquals(22, watch.execute(null,new Object[]{2},null,null,0,null));
        GroovyLibraries.unload(NS);
        assertThrows(Throwable.class, () -> GroovyBundle.eval("helper.version()",loader));
    }

    @Test
    void optionalFieldsOnlyRunWhenSelectedAndIsolateErrors() throws Throwable {
        GroovyLibraries.Field missing = field("missing","notSelected");
        missing.requires = Collections.singletonList("org.example.NotPresent");
        List<GroovyLibraries.Field> fields = Arrays.asList(field("thread","threadValue"),
                field("bad","bad"),field("nil","nil"),field("unused","notSelected"),missing);
        GroovyLibraries.publish(NS,"def threadValue(){args[0]}; def bad(){throw new Exception('test')}; "
                +"def nil(){null}; def notSelected(){throw new AssertionError('must not execute')}",fields,loader);
        WatchScript watch = WatchScript.compile("",false,loader,Arrays.asList("helper.thread","helper.bad","helper.nil","helper.missing"));
        WatchScript.Output output = watch.executeDetailed(null,new Object[]{"one"},null,null,0,null,null);
        assertFalse(output.hasScript);
        assertEquals("one", output.fields.get("helper.thread"));
        assertTrue(String.valueOf(output.fields.get("helper.bad")).contains("test"));
        assertTrue(String.valueOf(output.fields.get("helper.missing")).contains("Missing dependency"));
        assertFalse(output.fields.containsKey("helper.nil"));
        assertFalse(output.fields.containsKey("helper.unused"));
        assertEquals("two", watch.executeDetailed(null,new Object[]{"two"},null,null,0,null,null).fields.get("helper.thread"));
    }

    @Test
    void moduleClassesResolveAgainstEachTargetLoader() throws Throwable {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        ClassLoader first = new TestLoaders.NullParentLoader(bytes);
        ClassLoader second = new TestLoaders.NullParentLoader(bytes);
        GroovyLibraries.publish(NS, "def type(){w.core.LoaderWatchTarget.class}",null,first);
        WatchScript a = WatchScript.compile("helper.type()",true,first);
        WatchScript b = WatchScript.compile("helper.type()",true,second);
        assertSame(first.loadClass("w.core.LoaderWatchTarget"),a.execute(null,new Object[0],null,null,0,null));
        assertSame(second.loadClass("w.core.LoaderWatchTarget"),b.execute(null,new Object[0],null,null,0,null));
    }

    @Test
    void exampleModulesReadOnlyCurrentThreadContext(@org.junit.jupiter.api.io.TempDir java.nio.file.Path fixture) throws Throwable {
        // Test-only APIs model thread-local context. These are not vendor-library integration tests.
        Map<String,String> sources = new LinkedHashMap<>();
        sources.put("io/opentelemetry/api/trace/Span.java",
                "package io.opentelemetry.api.trace; public class Span { private static final ThreadLocal<String> ID = new ThreadLocal<>(); "
                + "public static void set(String id){ID.set(id);} public static Span current(){return new Span();} "
                + "public Span getSpanContext(){return this;} public boolean isValid(){return ID.get()!=null;} public String getTraceId(){return ID.get();} }");
        sources.put("org/springframework/web/context/request/RequestContextHolder.java",
                "package org.springframework.web.context.request; public class RequestContextHolder { private static final ThreadLocal<Object> REQUEST=new ThreadLocal<>(); "
                + "public static void set(Object r){REQUEST.set(r);} public static Object getRequestAttributes(){return REQUEST.get();} }");
        sources.put("org/springframework/web/context/request/ServletRequestAttributes.java",
                "package org.springframework.web.context.request; public class ServletRequestAttributes { public ServletRequestAttributes getRequest(){return this;} "
                + "public String getMethod(){return \"GET\";} public String getRequestURI(){return \"/test\";} }");
        List<String> compilerArgs = new ArrayList<>(Arrays.asList("-d",fixture.toString()));
        for (Map.Entry<String,String> entry : sources.entrySet()) {
            java.nio.file.Path file = fixture.resolve(entry.getKey());
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.write(file,entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            compilerArgs.add(file.toString());
        }
        assertEquals(0,javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,compilerArgs.toArray(new String[0])));
        try (java.net.URLClassLoader targetLoader = new java.net.URLClassLoader(new java.net.URL[]{fixture.toUri().toURL()},null)) {
            String otel = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("examples/groovy-libraries/otel.groovy")),java.nio.charset.StandardCharsets.UTF_8);
            String http = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("examples/groovy-libraries/http.groovy")),java.nio.charset.StandardCharsets.UTF_8);
            GroovyLibraries.Field trace = new GroovyLibraries.Field();
            trace.id="otel.traceId"; trace.method="traceId";
            trace.requires=Collections.singletonList("io.opentelemetry.api.trace.Span");
            GroovyLibraries.Field request = new GroovyLibraries.Field();
            request.id="http.request"; request.method="request";
            request.requires=Collections.singletonList("org.springframework.web.context.request.RequestContextHolder");
            GroovyLibraries.publish("otel",otel,Collections.singletonList(trace),targetLoader);
            GroovyLibraries.publish("http",http,Collections.singletonList(request),targetLoader);
            try {
                assertNull(GroovyLibraries.run("otel",otel,Collections.singletonList(trace),"traceId",null,targetLoader).get("value"));
                WatchScript watch = WatchScript.compile("",false,targetLoader,Arrays.asList(trace.id,request.id));
                ExecutorService pool = Executors.newFixedThreadPool(2);
                try {
                    Future<Map<String,Object>> populated = pool.submit(() -> {
                        try {
                            targetLoader.loadClass("io.opentelemetry.api.trace.Span").getMethod("set",String.class).invoke(null,"trace-a");
                            Object attrs=targetLoader.loadClass("org.springframework.web.context.request.ServletRequestAttributes").newInstance();
                            targetLoader.loadClass("org.springframework.web.context.request.RequestContextHolder").getMethod("set",Object.class).invoke(null,attrs);
                            return watch.executeDetailed(null,new Object[0],null,null,0,null,null).fields;
                        } catch (Throwable e) { throw new RuntimeException(e); }
                    });
                    Future<Map<String,Object>> timer = pool.submit(() -> {
                        try { return watch.executeDetailed(null,new Object[0],null,null,0,null,null).fields; }
                        catch (Throwable e) { throw new RuntimeException(e); }
                    });
                    Map<String,Object> fields = populated.get(5,TimeUnit.SECONDS);
                    assertEquals("trace-a", fields.get(trace.id));
                    assertEquals("/test", ((Map<?,?>)fields.get(request.id)).get("uri"));
                    assertTrue(timer.get(5,TimeUnit.SECONDS).isEmpty());
                } finally { pool.shutdownNow(); }
            } finally {
                GroovyLibraries.unload("otel");
                GroovyLibraries.unload("http");
            }
        }
    }

    @Test
    void inFlightInvocationRetainsItsVersion() throws Throwable {
        GroovyLibraries.publish(NS,"def version(){1}",null,loader);
        WatchScript watch = WatchScript.compile("args[0].countDown(); args[1].await(); return helper.version()",true,loader);
        CountDownLatch entered = new CountDownLatch(1), resume = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Object> old = pool.submit(() -> {
                try { return watch.execute(null,new Object[]{entered,resume},null,null,0,null); }
                catch (Throwable e) { throw new RuntimeException(e); }
            });
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            GroovyLibraries.publish(NS,"def version(){2}",null,loader);
            resume.countDown();
            assertEquals(1,old.get(5,TimeUnit.SECONDS));
            assertEquals(2,watch.execute(null,new Object[]{entered,resume},null,null,0,null));
        } finally {
            resume.countDown();
            pool.shutdownNow();
        }
    }
}
