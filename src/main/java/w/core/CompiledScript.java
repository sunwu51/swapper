package w.core;

import w.core.asm.Tool;
import w.util.SpringUtils;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Bind live values on the caller thread, never on the compiler thread. */
abstract class CompiledScript {
    private final Method mdcReader;

    CompiledScript(ClassLoader targetLoader) {
        mdcReader = Tool.resolveMdcReader(targetLoader);
    }

    Map<String, Object> bindings(Object target, Object[] args) {
        Map<String, Object> values = new HashMap<>();
        values.put("target", target);
        values.put("args", args);
        values.put("ctx", SpringUtils.getSpringBootApplicationContext());
        Map<String, String> mdc = Tool.getMdcContextMap(mdcReader);
        values.put("mdc", mdc == null ? new HashMap<String, String>() : mdc);
        return values;
    }

    boolean isTextResult(Object value) {
        return value instanceof String;
    }

    abstract Object skipBinding() throws ReflectiveOperationException;

    abstract Object execute(Map<String, Object> values, Class<?> returnType) throws Throwable;
}
