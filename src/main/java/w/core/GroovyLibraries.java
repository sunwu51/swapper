package w.core;

import w.Global;
import w.core.model.BaseClassTransformer;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.regex.Pattern;

/**
 * In-memory Groovy module registry. Sources are global to this agent; compiled
 * versions are prepared separately against each target ClassLoader. Publishing
 * does not execute user functions, and hits never acquire the management lock.
 */
public final class GroovyLibraries {
    private static final Set<String> RESERVED = new HashSet<>(Arrays.asList(
            "target", "args", "ctx", "mdc", "result", "error", "cost", "line", "locals",
            "skip", "proceed", "binding", "this", "super", "class", "def", "return", "null",
            "true", "false", "new", "import", "package"));
    private static final List<WeakReference<ClassLoader>> prepared = new ArrayList<>();
    private static boolean bootstrapPrepared;
    private static volatile State state = new State(new LinkedHashMap<>(), new IdentityHashMap<>());
    private static long nextVersion;

    private GroovyLibraries() {}

    private static final class Definition {
        final String namespace, source;
        final long version;
        Definition(String namespace, String source, long version) {
            checkName(namespace);
            if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("source is required");
            this.namespace = namespace;
            this.source = source;
            this.version = version;
        }
    }

    private static final class Compiled {
        final Definition definition;
        final GroovyScript script;
        final String error;
        Compiled(Definition definition, GroovyScript script, String error) {
            this.definition = definition;
            this.script = script;
            this.error = error;
        }
    }

    private static final class State {
        final Map<String, Definition> definitions;
        final Map<ClassLoader, Map<String, Compiled>> loaders;
        State(Map<String, Definition> definitions, Map<ClassLoader, Map<String, Compiled>> loaders) {
            this.definitions = definitions;
            this.loaders = loaders;
        }
    }

    private static void checkName(String name) {
        if (name == null || !name.matches("[A-Za-z_][A-Za-z0-9_]*") || RESERVED.contains(name)) {
            throw new IllegalArgumentException("Invalid or reserved module namespace: " + name);
        }
    }

    private static Compiled compile(Definition definition, ClassLoader loader) throws Exception {
        GroovyScript script = GroovyScript.compileModule(definition.source, loader);
        return new Compiled(definition, script, null);
    }

    private static Compiled tryCompile(Definition definition, ClassLoader loader) {
        try {
            return compile(definition, loader);
        } catch (Exception | LinkageError e) {
            return new Compiled(definition, null, e.toString());
        }
    }

    private static void remember(ClassLoader loader) {
        if (loader == null) { bootstrapPrepared = true; return; }
        prepared.removeIf(ref -> ref.get() == null);
        for (WeakReference<ClassLoader> ref : prepared) if (ref.get() == loader) return;
        prepared.add(new WeakReference<>(loader));
    }

    /** Called at Watch/Change installation or before an interactive Eval, not on hits. */
    public static synchronized void prepare(ClassLoader loader) {
        remember(loader);
        State before = state;
        if (before.loaders.containsKey(loader) || before.definitions.isEmpty()) return;
        Map<String, Compiled> modules = new LinkedHashMap<>();
        for (Definition def : before.definitions.values()) {
            modules.put(def.namespace, tryCompile(def, loader));
        }
        Map<ClassLoader, Map<String, Compiled>> loaders = new IdentityHashMap<>(before.loaders);
        loaders.put(loader, modules);
        state = new State(before.definitions, loaders);
    }

    public static Map<String, Object> validate(String namespace, String source,
                                                ClassLoader loader) throws Exception {
        Definition def = new Definition(namespace, source, 0);
        Compiled compiled = compile(def, loader);
        return describe(compiled.definition, compiled);
    }

    public static Map<String, Object> run(String namespace, String source,
                                          String method, List<?> args, ClassLoader loader) throws Throwable {
        Definition def = new Definition(namespace, source, 0);
        Compiled compiled = compile(def, loader);
        prepare(loader);
        if (method == null || !compiled.script.hasFunction(method, -1)) {
            throw new IllegalArgumentException("Unknown declared function: " + method);
        }
        Object[] arguments = args == null ? new Object[0] : args.toArray();
        long start = System.nanoTime();
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            Map<String, Object> values = compiled.script.bindings(null, arguments);
            Invocation invocation = invocation(loader, values);
            invocation.bindExcept(namespace);
            Object module = compiled.script.newInstance(values);
            values.put(namespace, module);
            Object result = compiled.script.invokeFunction(module, method, arguments);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("value", result == null ? null : String.valueOf(result));
            out.put("type", result == null ? null : result.getClass().getName());
            out.put("elapsedMs", (System.nanoTime() - start) / 1_000_000.0);
            return out;
        } finally {
            if (thread.getContextClassLoader() != original) thread.setContextClassLoader(original);
        }
    }

    public static synchronized Map<String, Object> publish(String namespace, String source,
                                                            ClassLoader loader) throws Exception {
        Definition definition = new Definition(namespace, source, ++nextVersion);
        State before = state;
        // Compile the chosen target first. Never replace a working version if its new compilation fails.
        Compiled selected = compile(definition, loader);
        Map<ClassLoader, Map<String, Compiled>> loaders = new IdentityHashMap<>();
        Set<ClassLoader> targets = Collections.newSetFromMap(new IdentityHashMap<>());
        if (bootstrapPrepared) targets.add(null);
        for (WeakReference<ClassLoader> ref : prepared) {
            ClassLoader target = ref.get();
            if (target != null) targets.add(target);
        }
        targets.addAll(before.loaders.keySet());
        targets.add(loader);
        for (ClassLoader target : targets) {
            Map<String, Compiled> old = before.loaders.get(target);
            Map<String, Compiled> modules = old == null ? new LinkedHashMap<>() : new LinkedHashMap<>(old);
            if (old == null) {
                for (Definition def : before.definitions.values()) {
                    if (!definition.namespace.equals(def.namespace)) {
                        modules.put(def.namespace, tryCompile(def, target));
                    }
                }
            }
            Compiled previous = modules.get(definition.namespace);
            Compiled next;
            if (target == loader) next = selected;
            else if (previous != null && previous.script != null) next = compile(definition, target);
            else next = tryCompile(definition, target);
            modules.put(definition.namespace, next);
            loaders.put(target, modules);
        }
        Map<String, Definition> definitions = new LinkedHashMap<>(before.definitions);
        definitions.put(definition.namespace, definition);
        remember(loader);
        state = new State(definitions, loaders);
        return describe(definition, selected);
    }

    /** Refuses while an installed script needs the module: a replacement would start failing its callers. */
    public static void unload(String namespace) {
        List<String> users = users(namespace, state.definitions);
        if (!users.isEmpty()) {
            throw new IllegalStateException(namespace + " is still used by " + String.join(", ", users)
                    + ". Remove these transformers first.");
        }
        remove(namespace);
    }

    private static List<String> users(String namespace, Map<String, Definition> definitions) {
        // Modules may call each other, so collect every module that leads to this one.
        Set<String> affected = new LinkedHashSet<>(Collections.singleton(namespace));
        boolean grown;
        do {
            grown = false;
            for (Definition def : definitions.values()) {
                if (mentions(def.source, affected)) grown |= affected.add(def.namespace);
            }
        } while (grown);
        List<String> users = new ArrayList<>();
        synchronized (Global.class) {
            for (BaseClassTransformer transformer : Global.transformers) {
                String source = transformer.groovySource();
                if (source != null && mentions(source, affected)) {
                    users.add(transformer.desc() + " (" + transformer.getUuid() + ")");
                }
            }
        }
        return users;
    }

    /** Textual, so a comment or an equally named variable also counts. */
    private static boolean mentions(String source, Set<String> namespaces) {
        return Pattern.compile("(?<![\\w$.])(?:" + String.join("|", namespaces) + ")(?![\\w$])").matcher(source).find();
    }

    private static synchronized void remove(String namespace) {
        State before = state;
        Map<String, Definition> definitions = new LinkedHashMap<>(before.definitions);
        if (definitions.remove(namespace) == null) throw new IllegalArgumentException("Unknown module: " + namespace);
        Map<ClassLoader, Map<String, Compiled>> loaders = new IdentityHashMap<>();
        for (Map.Entry<ClassLoader, Map<String, Compiled>> entry : before.loaders.entrySet()) {
            Map<String, Compiled> modules = new LinkedHashMap<>(entry.getValue());
            modules.remove(namespace);
            if (!modules.isEmpty()) loaders.put(entry.getKey(), modules);
        }
        state = new State(definitions, loaders);
    }

    public static List<Map<String, Object>> list(ClassLoader loader) {
        prepare(loader);
        State current = state;
        Map<String, Compiled> modules = current.loaders.get(loader);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Definition def : current.definitions.values()) {
            result.add(describe(def, modules == null ? null : modules.get(def.namespace)));
        }
        return result;
    }

    private static Map<String, Object> describe(Definition def, Compiled compiled) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("namespace", def.namespace);
        out.put("source", def.source);
        out.put("version", def.version);
        out.put("available", compiled != null && compiled.script != null);
        out.put("error", compiled == null ? null : compiled.error);
        out.put("methods", compiled == null || compiled.script == null ? Collections.emptyList() : compiled.script.functions());
        return out;
    }

    static Invocation invocation(ClassLoader loader, Map<String, Object> values) {
        Map<String, Compiled> modules = state.loaders.get(loader);
        return new Invocation(loader, modules == null ? Collections.emptyMap() : modules, values);
    }

    static final class Invocation {
        final ClassLoader loader;
        final Map<String, Compiled> modules;
        final Map<String, Object> values;
        final Map<String, Object> instances = new HashMap<>();
        final Map<String, Throwable> failures = new HashMap<>();
        Invocation(ClassLoader loader, Map<String, Compiled> modules, Map<String, Object> values) {
            this.loader = loader;
            this.modules = modules;
            this.values = values;
        }

        private Object instance(Compiled compiled) throws Throwable {
            String name = compiled.definition.namespace;
            Object existing = instances.get(name);
            if (existing != null) return existing;
            Throwable failure = failures.get(name);
            if (failure != null) throw failure;
            try {
                Object instance = compiled.script.newInstance(values);
                instances.put(name, instance);
                values.put(name, instance);
                return instance;
            } catch (Throwable e) {
                failures.put(name, e);
                throw e;
            }
        }

        void bindAll() {
            bindExcept(null);
        }

        void bindExcept(String excluded) {
            for (Compiled compiled : modules.values()) {
                if (compiled.script != null && !compiled.definition.namespace.equals(excluded)) {
                    try { instance(compiled); }
                    catch (Throwable ignored) { /* A failed module must not suppress other modules or a Watch hit. */ }
                }
            }
        }

    }
}
