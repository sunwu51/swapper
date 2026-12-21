package w.core;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Map;

/** Bound once at installation. Only JDK types cross the bootstrap bridge. */
public final class GroovyReplacement {
    private final GroovyScript script;

    private GroovyReplacement(GroovyScript script) {
        this.script = script;
    }

    public static MethodHandle compile(String body, ClassLoader loader, String className) throws Exception {
        GroovyReplacement replacement = new GroovyReplacement(GroovyScript.compile(body, loader, className));
        MethodType type = MethodType.methodType(Object.class, Object.class, Object[].class,
                Class.class, MethodHandle.class);
        return MethodHandles.lookup().findVirtual(GroovyReplacement.class, "invoke", type).bindTo(replacement);
    }

    private Object invoke(Object target, Object[] args, Class<?> returnType, MethodHandle original) throws Throwable {
        Map<String, Object> values = script.bindings(target, args);
        if (original != null) {
            MethodHandle call = original.asFixedArity();
            if (call.type().parameterCount() != args.length) {
                call = call.bindTo(target);
            }
            values.put("proceed", script.methodClosure(new Proceed(call, args), "call"));
        }
        return script.execute(values, returnType);
    }

    public static final class Proceed {
        private final MethodHandle call;
        private final Object[] args;
        private boolean called;

        private Proceed(MethodHandle call, Object[] args) {
            this.call = call;
            this.args = args;
        }

        public synchronized Object call() throws Throwable {
            if (called) {
                throw new IllegalStateException("proceed() can only be called once per interception");
            }
            called = true;
            return call.invokeWithArguments(args);
        }
    }
}
