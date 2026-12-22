package w.core;

import java.lang.ref.WeakReference;
import java.util.*;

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

    public static final class Field {
        public String id;
        public String label;
        public String group;
        public String method;
        public List<String> requires = Collections.emptyList();
    }

    private static final class Definition {
        final String namespace, source;
        final List<Field> fields;
        final long version;
        final boolean enabled;
        Definition(String namespace, String source, List<Field> fields, long version, boolean enabled) {
            checkName(namespace);
            if (source == null || source.trim().isEmpty()) throw new IllegalArgumentException("source is required");
            this.namespace = namespace;
            this.source = source;
            this.fields = copyFields(namespace, fields);
            this.version = version;
            this.enabled = enabled;
        }
    }

    private static final class Compiled {
        final Definition definition;
        final GroovyScript script;
        final String error;
        final Map<String, String> fieldErrors;
        Compiled(Definition definition, GroovyScript script, String error, ClassLoader loader) {
            this.definition = definition;
            this.script = script;
            this.error = error;
            this.fieldErrors = new HashMap<>();
            if (script != null) for (Field f : definition.fields) fieldErrors.put(f.id, missing(f, loader));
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

    private static List<Field> copyFields(String namespace, List<Field> fields) {
        List<Field> copy = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        if (fields != null) for (Field field : fields) {
            if (field == null || field.id == null || !field.id.startsWith(namespace + ".")
                    || !field.id.matches("[A-Za-z_][A-Za-z0-9_.-]*")
                    || field.method == null || !field.method.matches("[A-Za-z_][A-Za-z0-9_]*")
                    || !ids.add(field.id)) {
                throw new IllegalArgumentException("Fields require a unique namespace-prefixed id and method");
            }
            Field f = new Field();
            f.id = field.id;
            f.label = field.label == null ? field.id : field.label;
            f.group = field.group == null ? namespace : field.group;
            f.method = field.method;
            f.requires = field.requires == null ? Collections.emptyList() : new ArrayList<>(field.requires);
            copy.add(f);
        }
        return Collections.unmodifiableList(copy);
    }

    private static Compiled compile(Definition definition, ClassLoader loader) throws Exception {
        GroovyScript script = GroovyScript.compileModule(definition.source, loader);
        for (Field f : definition.fields) {
            if (!script.hasFunction(f.method, 0)) {
                throw new IllegalArgumentException("Optional field " + f.id + " requires declared zero-argument method " + f.method);
            }
        }
        return new Compiled(definition, script, null, loader);
    }

    private static Compiled tryCompile(Definition definition, ClassLoader loader) {
        try {
            return compile(definition, loader);
        } catch (Exception | LinkageError e) {
            return new Compiled(definition, null, e.toString(), loader);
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
            if (def.enabled) modules.put(def.namespace, tryCompile(def, loader));
        }
        Map<ClassLoader, Map<String, Compiled>> loaders = new IdentityHashMap<>(before.loaders);
        loaders.put(loader, modules);
        state = new State(before.definitions, loaders);
    }

    public static Map<String, Object> validate(String namespace, String source, List<Field> fields,
                                                ClassLoader loader) throws Exception {
        Definition def = new Definition(namespace, source, fields, 0, true);
        Compiled compiled = compile(def, loader);
        return describe(compiled.definition, compiled, loader);
    }

    public static Map<String, Object> run(String namespace, String source, List<Field> fields,
                                          String method, List<?> args, ClassLoader loader) throws Throwable {
        Definition def = new Definition(namespace, source, fields, 0, true);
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

    public static synchronized Map<String, Object> publish(String namespace, String source, List<Field> fields,
                                                            ClassLoader loader) throws Exception {
        Definition definition = new Definition(namespace, source, fields, ++nextVersion, true);
        return install(definition, loader);
    }

    private static Map<String, Object> install(Definition definition, ClassLoader loader) throws Exception {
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
                    if (def.enabled && !definition.namespace.equals(def.namespace)) {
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
        return describe(definition, selected, loader);
    }

    public static synchronized void disable(String namespace) {
        remove(namespace, false);
    }

    public static synchronized void unload(String namespace) {
        remove(namespace, true);
    }

    private static void remove(String namespace, boolean delete) {
        State before = state;
        Definition old = before.definitions.get(namespace);
        if (old == null) throw new IllegalArgumentException("Unknown module: " + namespace);
        Map<String, Definition> definitions = new LinkedHashMap<>(before.definitions);
        if (delete) definitions.remove(namespace);
        else definitions.put(namespace, new Definition(old.namespace, old.source, old.fields, old.version, false));
        Map<ClassLoader, Map<String, Compiled>> loaders = new IdentityHashMap<>();
        for (Map.Entry<ClassLoader, Map<String, Compiled>> entry : before.loaders.entrySet()) {
            Map<String, Compiled> modules = new LinkedHashMap<>(entry.getValue());
            modules.remove(namespace);
            if (!modules.isEmpty()) loaders.put(entry.getKey(), modules);
        }
        state = new State(definitions, loaders);
    }

    public static synchronized Map<String, Object> enable(String namespace, ClassLoader loader) throws Exception {
        Definition old = state.definitions.get(namespace);
        if (old == null) throw new IllegalArgumentException("Unknown module: " + namespace);
        return install(new Definition(old.namespace, old.source, old.fields, ++nextVersion, true), loader);
    }

    public static List<Map<String, Object>> list(ClassLoader loader) {
        prepare(loader);
        State current = state;
        Map<String, Compiled> modules = current.loaders.get(loader);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Definition def : current.definitions.values()) {
            result.add(describe(def, modules == null ? null : modules.get(def.namespace), loader));
        }
        return result;
    }

    private static Map<String, Object> describe(Definition def, Compiled compiled, ClassLoader loader) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("namespace", def.namespace);
        out.put("source", def.source);
        out.put("version", def.version);
        out.put("enabled", def.enabled);
        out.put("available", compiled != null && compiled.script != null);
        out.put("error", compiled == null ? null : compiled.error);
        out.put("methods", compiled == null || compiled.script == null ? Collections.emptyList() : compiled.script.functions());
        List<Map<String, Object>> fields = new ArrayList<>();
        for (Field f : def.fields) {
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("id", f.id);
            field.put("label", f.label);
            field.put("group", f.group);
            field.put("method", f.method);
            field.put("requires", f.requires);
            String error = compiled == null ? "Module disabled" : compiled.error;
            if (error == null) error = compiled.fieldErrors.get(f.id);
            field.put("available", error == null);
            field.put("error", error);
            fields.add(field);
        }
        out.put("fields", fields);
        return out;
    }

    private static String missing(Field field, ClassLoader loader) {
        for (String name : field.requires) {
            try {
                Class.forName(name, false, loader);
            } catch (ClassNotFoundException | LinkageError e) {
                return "Missing dependency: " + name;
            }
        }
        return null;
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

        Map<String, Object> fields(List<String> selected) {
            Map<String, Object> output = new LinkedHashMap<>();
            if (selected == null) return output;
            for (String id : selected) {
                if (id == null || !id.contains(".")) continue;
                Compiled compiled = modules.get(id.substring(0, id.indexOf('.')));
                if (compiled == null || compiled.script == null) {
                    output.put(id, Collections.singletonMap("error", "Module unavailable or unloaded"));
                    continue;
                }
                Field field = compiled.definition.fields.stream().filter(f -> id.equals(f.id)).findFirst().orElse(null);
                if (field == null) {
                    output.put(id, Collections.singletonMap("error", "Unknown optional field"));
                    continue;
                }
                String error = compiled.fieldErrors.get(field.id);
                if (error != null) {
                    output.put(id, Collections.singletonMap("error", error));
                    continue;
                }
                try {
                    Object value = compiled.script.invokeFunction(instance(compiled), field.method, new Object[0]);
                    if (value != null) output.put(id, value);
                } catch (Throwable e) {
                    output.put(id, Collections.singletonMap("error", e.toString()));
                }
            }
            return output;
        }
    }
}
