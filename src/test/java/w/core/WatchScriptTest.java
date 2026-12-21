package w.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WatchScriptTest {
    @Test
    void resolvesSameNameAgainstTargetAndPreservesCallerLoader() throws Throwable {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        for (int i = 0; i < 2; i++) {
            ClassLoader target = new TestLoaders.NullParentLoader(bytes);
            WatchScript script = WatchScript.compile("assert Thread.currentThread().contextClassLoader == args[0]; "
                    + "assert mdc.isEmpty(); return w.core.LoaderWatchTarget.class", false, null, target);
            assertSame(original, Thread.currentThread().getContextClassLoader());
            assertSame(target.loadClass("w.core.LoaderWatchTarget"),
                    script.execute(null, new Object[]{original}, null, null, 1, null));
        }
    }

    @Test
    void exposesSpringAndCopiesMdcAtEachHitWithoutLocals() throws Throwable {
        WatchScript script = WatchScript.compile("assert !binding.hasVariable('locals'); "
                + "def id = mdc.requestId; mdc.requestId = 'changed'; return [ctx, id]",
                true, null, getClass().getClassLoader());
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
        assertThrows(IllegalArgumentException.class, () -> WatchScript.compile("if (", false, null, null));
        assertThrows(IllegalArgumentException.class, () -> WatchScript.compile("", true, null, null));
        assertThrows(IllegalArgumentException.class, () -> WatchScript.compile("1", false, "x", null));
        WatchScript script = WatchScript.compile("if (error) return skip(); return null", true, null, null);
        assertSame(WatchScript.skip(), script.execute(null, null, null, new Exception(), 1, null));
        assertNull(script.execute(null, null, null, null, 1, null));
    }
}
