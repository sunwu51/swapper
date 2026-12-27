package w.util;

import org.junit.jupiter.api.Test;

import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import java.net.URL;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class PackagedGroovyIT {
    @Test
    void discoversAndRunsGroovyFromShadedAgentWithoutMavenDependencies() throws Exception {
        URL jar = Paths.get(System.getProperty("swapper.jar")).toUri().toURL();
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (JarInJarClassLoader loader = new JarInJarClassLoader(jar, "W-INF/lib",
                ClassLoader.getSystemClassLoader().getParent())) {
            thread.setContextClassLoader(loader);
            ScriptEngine engine = new ScriptEngineManager(loader).getEngineByName("groovy");
            assertNotNull(engine);
            assertSame(loader, engine.getClass().getClassLoader());
            assertEquals("{\"sum\":6}", engine.eval("groovy.json.JsonOutput.toJson([sum: [1, 2, 3].sum()])"));
        } finally {
            thread.setContextClassLoader(previous);
        }
    }
}
