package w.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import w.web.message.MessageType;
import w.web.message.WatchMessage;

import javax.tools.ToolProvider;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class WatchScriptTest {
    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void libraryErrorsIdentifyTheirSourceAndCannotEscapeTempDirectory() {
        WatchMessage message = new WatchMessage();
        message.setEngine("kotlin");
        message.setScript("1");
        message.setLibraries(java.util.Collections.singletonMap("../bad", "object bad"));
        assertThrows(IllegalArgumentException.class, () -> WatchScript.fromRequest(message, true, null));
        message.setLibraries(java.util.Collections.singletonMap("tenant", "fun broken() = missingName"));
        Exception error = assertThrows(IllegalArgumentException.class,
                () -> WatchScript.fromRequest(message, true, getClass().getClassLoader()));
        assertTrue(error.getMessage().contains("Library_tenant.kt:1:"), error.getMessage());
        message.setEngine("groovy");
        assertThrows(IllegalArgumentException.class, () -> WatchScript.fromRequest(message, true, null));
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void kotlinContextTypeFollowsTargetLoader(@TempDir Path classes) throws Throwable {
        Path source = classes.resolve("ApplicationContext.java");
        Files.write(source, ("package org.springframework.context; public interface ApplicationContext {"
                + " Object getBean(String name); }").getBytes(StandardCharsets.UTF_8));
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-d", classes.toString(), source.toString()));
        try (URLClassLoader loader = new URLClassLoader(new URL[]{classes.toUri().toURL()}, null)) {
            KotlinScript script = KotlinScript.compile("ctx?.getBean(\"demo\")", loader, MessageType.WATCH, false);
            Map<String, Object> values = script.bindings(null, new Object[0]);
            values.put("cost", 0L);
            values.put("ctx", Proxy.newProxyInstance(loader,
                    new Class<?>[]{loader.loadClass("org.springframework.context.ApplicationContext")},
                    (proxy, method, args) -> args[0]));
            assertEquals("demo", script.execute(values, Object.class));
            values.put("ctx", new Object());
            assertNull(script.execute(values, Object.class));
            values.put("ctx", null);
            assertNull(script.execute(values, Object.class));
        }
        try (URLClassLoader isolated = new URLClassLoader(new URL[0], null)) {
            KotlinScript script = KotlinScript.compile("ctx", isolated, MessageType.WATCH, false);
            Map<String, Object> values = script.bindings(null, new Object[0]);
            values.put("cost", 0L);
            Object context = new Object();
            values.put("ctx", context);
            assertSame(context, script.execute(values, Object.class));
        }
    }

    @Test
    void identifiesSwapperGroovyScriptsWithoutFilteringHostGroovy() throws Exception {
        assertFalse(w.util.ClassLoaderUtils.isTemporaryClassLoader(null));
        try (groovy.lang.GroovyClassLoader host = new groovy.lang.GroovyClassLoader()) {
            assertFalse(w.util.ClassLoaderUtils.isTemporaryClassLoader(host.parseClass("return 1").getClassLoader()));
            GroovyScript script = GroovyScript.compile("return 1", host);
            Object instance = script.newInstance(new java.util.HashMap<>());
            assertTrue(w.util.ClassLoaderUtils.isTemporaryClassLoader(instance.getClass().getClassLoader()));
        }
    }

    @Test
    void selectsGroovyByDefaultAndRejectsAmbiguousSources() throws Throwable {
        WatchMessage message = new WatchMessage();
        message.setScript("return 7");
        assertEquals("return 7", message.groovySource());
        WatchScript script = WatchScript.fromRequest(message, true, null);
        assertEquals(7, script.execute(null, null, null, null, 0, null));
        message.setGroovy("return 8");
        assertThrows(IllegalArgumentException.class, () -> WatchScript.fromRequest(message, false, null));
        message.setScript(null);
        message.setEngine("kotlin");
        assertThrows(IllegalArgumentException.class, () -> WatchScript.fromRequest(message, false, null));
        message.setEngine("unknown");
        assertThrows(IllegalArgumentException.class, () -> WatchScript.fromRequest(message, false, null));
    }

    @Test
    void missingPluginFailsOnlyForKotlin(@TempDir Path empty) throws Exception {
        String original = System.setProperty("swapper.kotlin.dir", empty.toString());
        try {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> KotlinExec.execute("fun exec() = true", null));
            assertTrue(error.getMessage().contains("plugins/kotlin/pom.xml")
                    || error.getMessage().contains("wget -O swapper-kotlin.jar.part"), error.getMessage());
            assertNotNull(WatchScript.compile("return 1", false, null));
        } finally {
            if (original == null) System.clearProperty("swapper.kotlin.dir");
            else System.setProperty("swapper.kotlin.dir", original);
        }
    }

    @Test
    void resolvesSameNameAgainstTargetAndPreservesCallerLoader() throws Throwable {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        for (int i = 0; i < 2; i++) {
            ClassLoader target = new TestLoaders.NullParentLoader(bytes);
            WatchScript script = WatchScript.compile("assert Thread.currentThread().contextClassLoader == args[0]; "
                    + "assert mdc.isEmpty(); return w.core.LoaderWatchTarget.class", false, target);
            assertSame(original, Thread.currentThread().getContextClassLoader());
            assertSame(target.loadClass("w.core.LoaderWatchTarget"),
                    script.execute(null, new Object[]{original}, null, null, 1, null));
        }
    }

    @Test
    void exposesSpringAndCopiesMdcAtEachHitWithoutLocals() throws Throwable {
        WatchScript script = WatchScript.compile("assert !binding.hasVariable('locals'); "
                + "def id = mdc.requestId; mdc.requestId = 'changed'; return [ctx, id]",
                true, getClass().getClassLoader());
        try {
            for (String id : new String[]{"first", "second"}) {
                org.slf4j.MDC.put("requestId", id);
                assertEquals(java.util.Arrays.asList(w.util.SpringUtils.getSpringBootApplicationContext(), id),
                        script.execute(null, null, null, null, 0, null));
                assertEquals(id, org.slf4j.MDC.getCopyOfContextMap().get("requestId"));
            }
        } finally {
            org.slf4j.MDC.clear();
        }
    }

    @Test
    void validatesBeforeInstallationAndDistinguishesSkipFromNull() throws Throwable {
        assertThrows(IllegalArgumentException.class, () -> WatchScript.compile("if (", false, null));
        assertThrows(IllegalArgumentException.class, () -> WatchScript.compile("", true, null));
        WatchScript script = WatchScript.compile("if (error) return skip(); return null", true, null);
        assertSame(WatchScript.skip(), script.execute(null, null, null, new Exception(), 1, null));
        assertNull(script.execute(null, null, null, null, 1, null));
    }
}
