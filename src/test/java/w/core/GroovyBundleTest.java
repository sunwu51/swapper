package w.core;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import w.Global;
import w.util.SpringUtils;

class GroovyBundleTest {
    @Test
    void groovyClassLoaderShouldLoadAgentApisWithoutTargetLoaderVisibility() throws Exception {
        ClassLoader libraryLoader = new ClassLoader(null) {
            @Override
            public Class<?> loadClass(String name) throws ClassNotFoundException {
                throw new ClassNotFoundException(name);
            }
        };

        ClassLoader loader = new GroovyBundle.WGroovyClassLoader(libraryLoader, null);
        Assertions.assertSame(Global.class, loader.loadClass("w.Global"));
        Assertions.assertSame(SpringUtils.class, loader.loadClass("w.util.SpringUtils"));
        Assertions.assertSame(ExecBundle.class, loader.loadClass("w.core.ExecBundle"));
        Assertions.assertThrows(ClassNotFoundException.class, () -> loader.loadClass("w.App"));
    }

    @Test
    void parentWinsEvenForNamesUnderAgentPackages() throws Exception {
        byte[] bytes = TestLoaders.classBytes("w/core/LoaderWatchTarget.class");
        ClassLoader parent = new TestLoaders.NullParentLoader(bytes);
        ClassLoader target = new TestLoaders.NullParentLoader(bytes);
        ClassLoader loader = new GroovyBundle.WGroovyClassLoader(parent, target);
        Assertions.assertSame(parent.loadClass("w.core.LoaderWatchTarget"),
                loader.loadClass("w.core.LoaderWatchTarget"));
    }

    @Test
    void evalUsesTargetBeforeAgentAndFallsBackForIsolatedTargets() throws Exception {
        ClassLoader target = new TestLoaders.NullParentLoader(TestLoaders.classBytes("w/core/LoaderWatchTarget.class"));
        try {
            Assertions.assertSame(target.loadClass("w.core.LoaderWatchTarget"),
                    GroovyBundle.eval("w.core.LoaderWatchTarget.class", target));
            Assertions.assertSame(Global.class, GroovyBundle.eval("w.Global.class", target));
        } finally {
            GroovyBundle.clearEngines();
        }
    }
}
