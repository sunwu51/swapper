package w.web;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import w.Global;
import w.core.ExecBundle;
import w.core.Engine;
import w.core.GroovyBundle;
import w.core.KotlinExec;
import w.core.compiler.KotlinPlugin;
import w.core.GroovyLibraries;
import w.core.MBeanBrowser;
import w.core.MBeanWriter;
import w.core.Swapper;
import w.core.ClassTargetResolver;
import w.core.model.SwapResult;
import w.util.RequestUtils;
import w.web.message.ChangeBodyMessage;
import w.web.message.ChangeResultMessage;
import w.web.message.ClassTargetMessage;
import w.web.message.DecompileMessage;
import w.web.message.DeleteMessage;
import w.web.message.EvalMessage;
import w.web.message.ExecMessage;
import w.web.message.FindSubclassesMessage;
import w.web.message.MonitorMessage;
import w.web.message.LineWatchMessage;
import w.web.message.OuterWatchMessage;
import w.web.message.ReplaceClassMessage;
import w.web.message.TraceMessage;
import w.web.message.WatchMessage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class McpDispatcher {
    private static final String JSONRPC = "2.0";

    private final Swapper swapper = Swapper.getInstance();

    public Map<String, Object> dispatch(String body) throws Exception {
        JSONObject request = JSON.parseObject(body);
        Object id = request.get("id");
        String method = request.getString("method");
        if (method == null || method.isEmpty()) {
            return error(id, -32600, "method is required");
        }

        if ("initialize".equals(method)) {
            return success(id, initializeResult());
        }
        if ("tools/list".equals(method)) {
            return success(id, toolsListResult());
        }
        if ("tools/call".equals(method)) {
            return success(id, callTool(request.getJSONObject("params"), id));
        }
        if ("ping".equals(method)) {
            return success(id, new HashMap<>());
        }
        if (method.startsWith("notifications/")) {
            return success(id, new HashMap<>());
        }

        return error(id, -32601, "method not found: " + method);
    }

    public static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> response = baseResponse(id);
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        response.put("error", error);
        return response;
    }

    private Map<String, Object> initializeResult() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", "2024-11-05");
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("tools", new LinkedHashMap<>());
        result.put("capabilities", capabilities);
        Map<String, Object> serverInfo = new LinkedHashMap<>();
        serverInfo.put("name", "JVMByteSwapTool");
        serverInfo.put("version", "0.0.1");
        result.put("serverInfo", serverInfo);
        return result;
    }

    private Map<String, Object> toolsListResult() {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("watch", "Supports precompiled Groovy or Kotlin on exit with optional scriptOnly output. Attach a diagnostic watch transformer to a method in the host JVM. Use this to observe method calls in the already-running Java process without restarting it. Default logs include req, res, exception and mdc. The synchronous result reports whether transformer installation and class retransformation succeeded, including per class/classloader apply results. Runtime method-hit output is asynchronous and is delivered through the /log event stream, not as this call's return value."));
        tools.add(tool("outer_watch", "Supports precompiled Groovy or Kotlin on exit with optional scriptOnly output. Attach a diagnostic transformer in the host JVM to observe a caller/outer method relationship. Use this when debugging how a target method is reached from surrounding application code. Arguments identify the concrete outer method and the inner/callee method to observe. Default logs include req, res, exception and mdc. The synchronous result reports transformer installation and retransformation status. Its data.inspectedCalls lists each matched bytecode call site with the original source line, outer and inner class#method signatures, and descriptors; later hit logs are streamed through /log. By default, outer_watch is call-site based and observes matching inner method calls directly present in the outer method bytecode. The inner callee owner is matched from bytecode call-sites, so interfaces or parent classes often do not match when the compiled call targets an implementation/anonymous/lambda class. For that case, use innerSignature like *#methodName to match the method name regardless of owner class. includeNested defaults to true so it recursively scans lambda implementation methods and anonymous inner classes referenced by the outer method, including multi-level nested lambdas and lambdas inside anonymous classes. Matching inner calls inside synchronously executed lambda/body methods can be observed. Each inspectedCalls entry also reports an outerDisplay field that maps the synthetic lambda$ method back to its source method name (for example w.core.Outer#method[lambda$5]), so nested call sites are easier to locate in the original code. Set includeNested=false to restrict observation to direct outer-method bytecode only. The call fails with \"nothing was instrumented\" if no call site matches innerSignature. Async/thread context propagation is not supported."));
        tools.add(tool("trace", "Attach a trace transformer to a method in the host JVM. Use this for runtime call tracing and lightweight execution diagnostics inside the attached Java process. Arguments identify the class, method, parameter types, and trace options. The call returns only installation/retransform success or failure. Trace hits and runtime observations are pushed asynchronously to /log. A sub-call that threw is shown with exception:N. Trace is call-site based: it records method-call bytecode executed inside the traced method, so lines with no method invocation, such as local assignments or simple arithmetic like int a = 10, do not produce separate trace entries. By default, trace records normal method-call bytecode inside the target method but intentionally skips constructors (<init>), toString, StringBuilder append, and most java.lang calls except java.lang.Thread to reduce noise and bytecode risk. includeNested defaults to true, so the tool also instruments lambda implementation methods and anonymous inner classes referenced by the traced method and synchronous lambda/body calls are included in the same trace summary. Set includeNested=false to restrict tracing to the target method itself. Asynchronous context propagation is not supported."));
        tools.add(tool("line_watch", "Log live locals, receiver and arguments before a source line without suspending the thread. Pass a precompiled Groovy or Kotlin script to log only its result instead of the locals. The method name and original source line select the target. Use decompile sourceLines to find them, including lambda$ methods. Pass descriptor only when overloads share that line. Requires LineNumberTable and LocalVariableTable. Loops and copied finally blocks may hit repeatedly. Agent prologues may share the first line and Kotlin inline lines may be synthetic. Read hits using read_logs."));
        tools.add(tool("monitor", "Measure one method in the host JVM over a fixed time window, starting now. Use this for the throughput, error rate and latency distribution of a specific method under real traffic; it does not generate load. Nothing is logged per call. When the window ends, one summary is written to /log and the transformer uninstalls itself: calls, success, exception count and rate, qps, unfinished calls, min/avg/max and approximate p50/p95/p99. The call returns as soon as installation finishes, so fetch the summary with read_logs using the same logId after duration seconds. Deleting the transformer or calling reset ends the window early and still writes the summary."));
        tools.add(tool("change_return_types", "Preview declared return types from class resources before change_body or change_result. Supply both inner fields for call sites. Groovy conversion errors reach the caller at invocation time."));
        tools.add(tool("change_body", "Use Groovy (default) or Java to hot-swap a method body in the host JVM by installing a bytecode transformer and retransformation. Use only when intentionally changing live behavior for diagnosis or emergency patching. Arguments identify the class/method/signature and replacement body definition. Replacement code can call w.bridge.DiagnosticBridge.info(...) or error(...) to emit logs even when the target uses an isolated ClassLoader. The synchronous result is a SwapResult that reports transformer UUID and per class/classloader retransformation success or failure."));
        tools.add(tool("change_result", "Hot-swap the result of an inner method call inside an outer method in the host JVM. Use this to alter a callee return value for controlled diagnosis without restarting the Java process. Arguments identify the concrete outer method, the inner/callee method call, and replacement Java or Groovy logic. In Groovy call proceed() zero or more times as the script requires; return a replacement directly to skip the original. For void calls the script return value is discarded. In Java modes, $1, $2, ... refer to the original innerMethod arguments; $_ is the final return value to provide to the outer method. Assigning $_ directly, for example $_ = xxx;, can skip running the original innerMethod. $proceed() calls the original innerMethod using the current $1, $2, ... values, so code can mutate arguments first, then call $_ = $proceed();. Use w.bridge.DiagnosticBridge.info(...) or error(...) for logs; the Bootstrap-visible bridge also works for targets loaded by isolated ClassLoaders. includeNested defaults to true so it recursively scans lambda implementation methods and anonymous inner classes referenced by the outer method, including multi-level nested lambdas and lambdas inside anonymous classes, so an inner call buried inside a lambda can still be intercepted. Set includeNested=false to only intercept direct bytecode calls of the outer method. The synchronous result's data.enhancedCalls lists every replaced call site with its source line and outer/inner signatures, so callers know exactly how many places were enhanced. The call fails with \"nothing was enhanced\" if no call site matches innerMethod. Later runtime effects are logged through /log if the transformer emits logs."));
        tools.add(tool("replace_class", "Replace a loaded class in the host JVM from base64-encoded bytecode. Use this for live class replacement when source has already been compiled externally. Arguments include the target class name and base64 class bytes. The result reports whether the class transformer was installed and whether retransformation succeeded for each affected loaded class/classloader."));
        tools.add(tool("decompile", "Decompile a class currently loaded in the host JVM. The synchronous structured result includes decompiled source, original-to-decompiled line mapping, sourceLines grouped by declaringClass, method, descriptor and originalLine with decompiledLines for line_watch, and every bytecode INVOKE* call site with outer and inner signatures suitable for outer_watch. The source is also emitted through the normal logging/output path."));
        tools.add(tool("find_subclasses", "Find loaded subclasses or interface implementations in the host JVM. The tool first locates already-loaded target Class objects by fully qualified className, including multiple classloaders, then scans all loaded classes with target.isAssignableFrom(candidate). The result lists matching candidate class names and classloader identities, along with the target classloader they matched."));
        tools.add(tool("list_classloaders", "List ClassLoaders in the host JVM. With className, returns every loaded Class object matching that name. Without className, returns every current ClassLoader with its identity hash and loaded-class counts. Pass a returned classLoaderHash to any class-targeting transformation when duplicate class names exist."));
        tools.add(tool("mbean", "Browse JMX MBeans in the host JVM, read-only. Use this for JVM memory, threads and GC, connection pools, "
                + "Tomcat, Kafka and other metrics the application already exposes, without instrumenting code. "
                + "list returns names without reading values. read returns attribute values, types and operation signatures. "
                + "Each attribute is read separately, so a failing one has its own error field and the others are still returned. "
                + "An attribute with neither value nor error is null. "
                + "Values that look like credentials are masked. "
                + "Attributes with editable true and operations with invokable true can be used with mbean_write."));
        tools.add(tool("mbean_write", "Change the live application through JMX: set one attribute or invoke one operation of one MBean. "
                + "Ask the user to confirm the exact MBean, attribute or operation and values first. Swapper reset cannot undo it. "
                + "Use mbean read before, to get the current value and the operation parameters. "
                + "set returns the previous value and the value read back afterwards, which the application may have adjusted. "
                + "invoke runs synchronously and cannot be cancelled. Each attempt is logged to /log. "
                + "Numbers, booleans, text, enums and arrays of these are supported. Use eval for other types."));
        tools.add(tool("exec", "Execute a complete source file against the selected classLoaderHash. Java (janino, default) replaces w.Exec and logs output. Kotlin requires the optional compiler plugin and runs a fresh top-level fun exec() once. Its return value is logged and returned as text."));
        tools.add(tool("eval", "Evaluate Groovy using a selected target ClassLoader. Use classLoaderHash to select it; when omitted, the current Global.getClassLoader() is used. Agent APIs such as w.Global and w.util.SpringUtils remain visible even when the target ClassLoader is isolated. Each target ClassLoader has an isolated Groovy engine and interactive binding, so variables persist across eval calls for the same loader but are not shared with other loaders. If the current process is a Spring application and its ApplicationContext has been detected, the built-in variable ctx is that Spring ApplicationContext, so agents can call ctx.getBean(SomeClass.class) or ctx.getBean(\"beanName\"). Only Groovy treats a leading ! as a shell command. The synchronous result returns a safe string representation of the expression result; complex host objects are not serialized as JSON. The same result is also logged to /log."));
        tools.add(tool("kotlin_plugin", "Check Kotlin support on the target JVM. Status returns the version, progress and "
                + "manual wget instructions. Only when explicitly requested by the user, install starts a target-side download "
                + "of the matching GitHub release. Poll status until ready or failed."));
        tools.add(tool("groovy_library", "Manage trusted Groovy helper modules in the target JVM. Actions: list, validate, run, publish, unload. Validate compiles without running functions. Run explicitly executes a draft function; runtime thread context may differ from a Watch hit. Publish atomically replaces a module after successful compilation. Use registered namespaces in Eval, Watch and Groovy replacements. Unload fails while an active transformer script uses the module."));
        tools.add(tool("read_logs", "Read recent JVMByteSwapTool logs captured inside the host JVM. Use this after installing asynchronous diagnostics such as watch, outer_watch, trace, monitor, exec, reset, or decompile to retrieve runtime output that was not part of the original tool response. The required logId argument is the same logId you passed in the previous diagnostic tool's arguments, for example the logId supplied to watch. Logs are filtered by this logId to avoid returning unrelated host JVM noise. Pass logId='*' only when you intentionally want all recent logs. When timeoutMs is greater than 0, this call waits briefly for matching future logs, which lets an agent call watch and then wait for the method-hit logs produced when the application later handles traffic."));
        tools.add(tool("delete_transformer", "Remove one installed transformer from the host JVM by UUID and retransform affected classes to roll back that transformer. Use list_transformers first when the UUID is unknown. The synchronous result reports delete success or the failure reason."));
        tools.add(tool("reset", "Remove all installed JVMByteSwapTool transformers from the host JVM and retransform affected classes to roll back instrumentation. This is a broad cleanup operation. The synchronous result reports reset success/failure, and cleanup progress/errors are also written to /log."));
        tools.add(tool("list_transformers", "Return a snapshot of active transformers currently installed in the host JVM. The result is grouped by class name and classloader identity, because the same class name may be loaded by multiple classloaders. Each entry includes trace id, transformer description, and UUID. Use this before delete_transformer or to understand current live instrumentation state."));
        result.put("tools", tools);
        return result;
    }

    private Map<String, Object> tool(String name, String description) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        if ("watch".equals(name) || "line_watch".equals(name) || "outer_watch".equals(name) || "exec".equals(name)) {
            description += " Missing Kotlin support means the target JVM needs the matching swapper-kotlin.jar."
                    + " Use kotlin_plugin status for the exact wget command and target directory. Compiling never starts a download.";
        }
        if ("change_body".equals(name) || "change_result".equals(name)) {
            description += " Groovy is dynamically typed and converts return values at runtime."
                    + " If conversion fails or a primitive receives null, the caller gets an exception."
                    + " Test before using in production. For stricter type checking, choose ASM or Javassist.";
        }
        tool.put("description", description);
        tool.put("inputSchema", inputSchema(name));
        return tool;
    }

    private Map<String, Object> inputSchema(String toolName) {
        Map<String, Object> schema = objectSchema();
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        switch (toolName) {
            case "watch":
                add(properties, "logId", stringProp("Optional correlation id for runtime logs emitted by this watch. Reuse this same value as read_logs.logId to fetch method-hit logs later."));
                add(properties, "signature", stringProp("Target method in the host JVM, formatted as fully.qualified.ClassName#methodName. Example: com.example.UserService#getUser."));
                addClassLoaderHash(properties);
                addMaxHit(properties);
                add(properties, "minCost", integerProp("Only emit runtime watch logs when invocation cost is at least this many milliseconds. Use 0 to log every hit."));
                add(properties, "printFormat", integerProp("Runtime value rendering format. 1 means toString, 2 means JSON serialization."));
                add(properties, "depthForJson", integerProp("Maximum JSON serialization depth when printFormat is 2. Defaults to 3 when omitted or non-positive."));
                addScriptFields(properties, "Exit hits expose target, args, result, error, cost (Long ms), ctx and mdc.");
                add(properties, "groovy", stringProp("Legacy Groovy-only alternative to script. Runs on the application thread at exit with target, args, result, error, cost (ms), ctx (detected Spring context or null) and mdc (thread snapshot or empty map). Return skip() to suppress a hit. Published groovy_library modules are bound by namespace, e.g. demo.add(1, 2). Use trusted read-only scripts."));
                add(properties, "scriptOnly", booleanProp("Requires script or groovy when true. Print only the result without the engine prefix. In both modes String and GString are raw text, other values follow printFormat. Defaults to false."));
                required.add("signature");
                break;
            case "list_classloaders":
                add(properties, "className", stringProp("Optional fully qualified loaded class name. Omit it to enumerate all current JVM ClassLoaders."));
                break;
            case "outer_watch":
                add(properties, "logId", stringProp("Optional correlation id for runtime logs emitted by this outer watch. Reuse this same value as read_logs.logId."));
                add(properties, "signature", stringProp("Outer/caller method in the host JVM, formatted as fully.qualified.ClassName#methodName."));
                addClassLoaderHash(properties);
                addMaxHit(properties);
                add(properties, "innerSignature", stringProp("Inner/callee method to observe inside the outer method, formatted as fully.qualified.ClassName#methodName or *#methodName. Use *#methodName when the callee may be compiled as an implementation class, anonymous inner class, or lambda target and an interface/parent-class name would not match the actual bytecode owner."));
                add(properties, "printFormat", integerProp("Runtime value rendering format. 1 means toString, 2 means JSON serialization."));
                add(properties, "depthForJson", integerProp("Maximum JSON serialization depth when printFormat is 2. Defaults to 3 when omitted or non-positive."));
                add(properties, "includeNested", booleanProp("Defaults to true. When true, also observe matching inner calls inside synchronous lambda implementation methods and anonymous inner classes referenced by the outer method. This only records while the same thread is actively executing the outer method; async executors or later callbacks are not propagated. Set false to observe only direct outer-method call-sites."));
                add(properties, "printLvt", booleanProp("Defaults to false. When true and LocalVariableTable debug information is available, capture the local variables in scope at the matched inner call and expose them as locals in the script. Append lvt to default output unless scriptOnly is enabled."));
                addScriptFields(properties, "Outer hits expose the enclosing target, inner args, result, error, "
                        + "cost (Long ms), line, ctx, mdc and, with printLvt, locals.");
                add(properties, "groovy", stringProp("Legacy Groovy-only alternative to script. Runs on the application thread at exit with target, args, result, error, cost (ms), ctx (detected Spring context or null) and mdc (thread snapshot or empty map). Outer watch uses the enclosing target, inner args/result/error and call-site line. Only printLvt=true binds locals (call-site values or an empty map), even with scriptOnly. Return skip() to suppress a hit. Published groovy_library modules are bound by namespace, e.g. demo.add(1, 2). Use trusted read-only scripts."));
                add(properties, "scriptOnly", booleanProp("Requires script or groovy when true. Print only the result without the engine prefix. In both modes String and GString are raw text, other values follow printFormat. Defaults to false."));
                required.add("signature");
                required.add("innerSignature");
                break;
            case "trace":
                add(properties, "logId", stringProp("Optional correlation id for runtime logs emitted by this trace. Reuse this same value as read_logs.logId to fetch trace-hit logs later."));
                add(properties, "signature", stringProp("Target method to trace in the host JVM, formatted as fully.qualified.ClassName#methodName."));
                addClassLoaderHash(properties);
                addMaxHit(properties);
                add(properties, "minCost", integerProp("Only emit trace summaries when total invocation cost is at least this many milliseconds. Use 0 to include every invocation."));
                add(properties, "ignoreZero", booleanProp("When true, omit traced sub-method entries whose measured cost is 0ms."));
                add(properties, "includeNested", booleanProp("Defaults to true. When true, also trace synchronous lambda implementation methods and anonymous inner classes referenced by the target method. Without this, calls inside lambda bodies are usually invisible because the JVM compiles them into separate synthetic methods. This does not propagate trace context across threads or async executors. Constructors, toString, StringBuilder append, and most java.lang calls are still skipped by trace filtering. Set false to trace only the target method itself."));
                required.add("signature");
                break;
            case "line_watch":
                add(properties, "logId", stringProp("Correlation id for read_logs."));
                add(properties, "signature", stringProp("Fully qualified binary class name and method, e.g. pkg.Service#run."));
                add(properties, "descriptor", stringProp("Optional JVM method descriptor (parameter and return types), e.g. (Ljava/lang/String;)V. Omit it unless overloads share the same source line; without it every overload containing the line is watched."));
                add(properties, "line", integerProp("Original source line (1..65535), independent of decompiled row."));
                add(properties, "printFormat", integerProp("1 toString (default), 2 JSON as in watch. The receiver is always shown as Class@hash."));
                add(properties, "depthForJson", integerProp("JSON depth from 1 to 5, default 3."));
                addScriptFields(properties, "Line hits expose locals (Map<String, Any?>), target, line, ctx and mdc. "
                        + "Only the result is logged.");
                add(properties, "groovy", stringProp("Legacy Groovy-only alternative to script. When present, only its result is logged and the variable dump is omitted. String and GString are raw text, other values follow printFormat. Runs on the application thread before the line with locals (map of live variable names to values, including parameters, e.g. locals.order.id), target (this or null), line, ctx (detected Spring context or null) and mdc (thread snapshot or empty map). args, result, error and cost are not bound. Return skip() to suppress a hit without consuming maxHit. Published groovy_library modules are bound by namespace, e.g. demo.add(1, 2). Use trusted read-only scripts."));
                addClassLoaderHash(properties);
                addMaxHit(properties);
                required.add("signature");
                required.add("line");
                break;
            case "monitor":
                add(properties, "logId", stringProp("Optional correlation id for the summary log. Reuse this same value as read_logs.logId to fetch the summary after the window ends."));
                add(properties, "signature", stringProp("Target method in the host JVM, formatted as fully.qualified.ClassName#methodName. Overloads are aggregated together, and each recursive call is counted."));
                addClassLoaderHash(properties);
                add(properties, "duration", integerProp("Window length in seconds, from 1 to 3600. Defaults to 60. Only calls that start and finish inside the window are counted; calls still running at the end are reported as unfinished."));
                required.add("signature");
                break;
            case "change_return_types":
                addChangeTargetProperties(properties);
                add(properties, "innerClassName", stringProp("Callee owner or *."));
                add(properties, "innerMethod", stringProp("Callee method name."));
                add(properties, "includeNested", booleanProp("Scan nested calls by default."));
                required.addAll(Arrays.asList("className", "method", "paramTypes"));
                break;
            case "change_body":
                add(properties, "logId", stringProp("Optional correlation id for install/retransform logs emitted by this change. Reuse this same value as read_logs.logId when needed."));
                addChangeTargetProperties(properties);
                add(properties, "body", stringProp("Groovy (default) takes a script without enclosing braces. Use target (null for static), args, ctx and mdc. Return the replacement value. The original body never runs and errors propagate. Published groovy_library modules are bound by namespace, e.g. demo.add(1, 2). Java modes take a replacement Java method body in braces, such as { return \"patched\"; }. In both Java modes $1, $2, ... are the method arguments; $_ and $proceed() are not available, return the new value instead. Use w.bridge.DiagnosticBridge.info(...) or error(...) for diagnostic logs; unlike w.Global, the bridge is visible to isolated ClassLoaders."));
                addEngine(properties, "Replacement engine.", "groovy", "asm", "javassist");
                add(properties, "mode", integerProp("Legacy alias. 2 means Groovy (default), 0 means Javassist, 1 means ASM. Omit when using engine."));
                required.add("className");
                required.add("method");
                required.add("paramTypes");
                required.add("body");
                break;
            case "change_result":
                add(properties, "logId", stringProp("Optional correlation id for install/retransform logs emitted by this change. Reuse this same value as read_logs.logId when needed."));
                addChangeTargetProperties(properties);
                add(properties, "innerClassName", stringProp("Class name of the inner method call to intercept. Use * to match by innerMethod regardless of owner where supported."));
                add(properties, "innerMethod", stringProp("Name of the inner method call whose result should be replaced."));
                add(properties, "body", stringProp("Groovy (default) binds target (inner receiver or null for static), args, ctx, mdc and proceed(). Return directly to skip the call, or change args and call proceed() zero or more times. Each call invokes the original with the current args; consider repeated side effects. Errors propagate unless caught by the script; there is no automatic retry. For void inner methods, proceed() returns null and the script return value is discarded. Published groovy_library modules are bound by namespace, e.g. demo.add(1, 2). Java modes take replacement code for the intercepted innerMethod call. $1, $2, ... are the original innerMethod arguments. $_ is the final return value; assign $_ = xxx; to return xxx without invoking the original innerMethod. $proceed() invokes the original innerMethod with the current $1, $2, ... values, so you can rewrite arguments before proceeding, for example: $1 = newValue; $_ = $proceed(); w.bridge.DiagnosticBridge.info(\"[mylog] the return value is \" + $_);. Use w.bridge.DiagnosticBridge.info(...) or error(...) for logs retrievable through /log/read_logs; unlike w.Global, the bridge is visible to isolated ClassLoaders."));
                addEngine(properties, "Replacement engine.", "groovy", "asm", "javassist");
                add(properties, "mode", integerProp("Legacy alias. 2 means Groovy (default), 0 means Javassist, 1 means ASM. Omit when using engine."));
                add(properties, "includeNested", booleanProp("Defaults to true. When true, also replace matching calls inside synchronous lambdas and anonymous inner classes of the outer method."));
                required.add("className");
                required.add("method");
                required.add("paramTypes");
                required.add("innerClassName");
                required.add("innerMethod");
                required.add("body");
                break;
            case "replace_class":
                add(properties, "logId", stringProp("Optional correlation id for logs emitted while replacing the class. Reuse this same value as read_logs.logId when needed."));
                add(properties, "className", stringProp("Fully qualified class name in the host JVM to replace. Example: com.example.UserService."));
                addClassLoaderHash(properties);
                add(properties, "content", stringProp("Base64-encoded .class file bytes to install into the already-loaded target class."));
                required.add("className");
                required.add("content");
                break;
            case "decompile":
                add(properties, "logId", stringProp("Optional correlation id for decompile output logs. Reuse this same value as read_logs.logId to fetch generated output."));
                add(properties, "className", stringProp("Fully qualified class name currently loaded in the host JVM to decompile. Example: com.example.UserService."));
                addClassLoaderHash(properties);
                required.add("className");
                break;
            case "find_subclasses":
                add(properties, "logId", stringProp("Optional correlation id for this lookup request."));
                add(properties, "className", stringProp("Fully qualified class or interface name already loaded in the host JVM. Example: com.example.UserService or java.lang.Runnable."));
                required.add("className");
                break;
            case "mbean":
                Map<String, Object> mbeanAction = stringProp("list finds names, read returns attribute values.");
                mbeanAction.put("enum", Arrays.asList("list", "read"));
                mbeanAction.put("default", "list");
                add(properties, "action", mbeanAction);
                add(properties, "query", stringProp("list only. An ObjectName pattern when it contains a colon, for example java.lang:*, otherwise case-insensitive text such as hikari. Omit to list everything."));
                add(properties, "objectName", stringProp("Required for read. An exact name such as java.lang:type=Memory, or a pattern to read several at once, such as java.lang:type=GarbageCollector,*"));
                Map<String, Object> attributes = prop("array", "read only. Attribute names to read. Omit to read all.");
                attributes.put("items", stringProp("Attribute name, for example HeapMemoryUsage."));
                add(properties, "attributes", attributes);
                add(properties, "server", stringProp("Optional MBeanServer id returned by list. Omit to search the platform server and every server registered by an application server."));
                add(properties, "limit", integerProp("Maximum MBeans to return. list defaults to 200 and allows 10000, read defaults to 50 and allows 500. truncated tells when more matched."));
                break;
            case "mbean_write":
                add(properties, "logId", stringProp("Optional correlation id for the log entry of this change. Reuse this same value as read_logs.logId."));
                Map<String, Object> writeAction = stringProp("set changes an attribute, invoke calls an operation.");
                writeAction.put("enum", Arrays.asList("set", "invoke"));
                add(properties, "action", writeAction);
                add(properties, "objectName", stringProp("Exact name of one MBean, no pattern. Example: com.zaxxer.hikari:type=PoolConfig (HikariPool-1)"));
                add(properties, "server", stringProp("MBeanServer id returned by mbean. Only required when the name exists in several servers."));
                add(properties, "attribute", stringProp("Required for set. Attribute name, for example MaximumPoolSize."));
                Map<String, Object> anyValue = new LinkedHashMap<>();
                anyValue.put("description", "Required for set. New value as JSON, null included. Scalars may also be text, use that for integers above 2^53. A masked ****** value is rejected.");
                add(properties, "value", anyValue);
                add(properties, "operation", stringProp("Required for invoke. Operation name, for example softEvictConnections."));
                Map<String, Object> invokeArgs = prop("array", "invoke only. Arguments in declared order, same rules as value. Omit when there are none.");
                invokeArgs.put("items", new LinkedHashMap<>());
                add(properties, "args", invokeArgs);
                Map<String, Object> signature = prop("array", "invoke only. Parameter types as returned by mbean read in parameters[].type. Only needed when overloads take the same number of arguments.");
                signature.put("items", stringProp("Type name, for example int or [Ljava.lang.String;"));
                add(properties, "signature", signature);
                required.add("action");
                required.add("objectName");
                break;
            case "exec":
                add(properties, "logId", stringProp("Optional correlation id for logs emitted by Global.info/Global.error inside w.Exec. Reuse this same value as read_logs.logId."));
                addExecutionClassLoaderHash(properties);
                add(properties, "body", stringProp("Java source for w.Exec with public void exec(), or a full Kotlin file with public top-level fun exec() and no parameters. Example Kotlin source: fun exec() = listOf(1, 2).sum(). Use Global.info for logs."));
                addEngine(properties, "Execution engine.", "janino", "kotlin");
                addKotlinLibraries(properties);
                add(properties, "mode", integerProp("Legacy reserved field, ignored."));
                required.add("body");
                break;
            case "eval":
                add(properties, "logId", stringProp("Optional correlation id for the eval result log. Reuse this same value as read_logs.logId."));
                addExecutionClassLoaderHash(properties);
                addEngine(properties, "Interactive engine.", "groovy");
                add(properties, "body", stringProp("Groovy accepts an expression or statement. If this is a detected Spring application, ctx is the live Spring ApplicationContext. Groovy Eval uses one interactive binding per selected ClassLoader, so variables assigned in one eval call remain available to later eval calls using the same classLoaderHash but not other loaders. Prefix with ! to run a shell command instead of Groovy."));
                required.add("body");
                break;
            case "kotlin_plugin":
                Map<String, Object> action = stringProp("status is read-only. install explicitly requests installation.");
                action.put("enum", Arrays.asList("status", "install"));
                action.put("default", "status");
                add(properties, "action", action);
                break;
            case "groovy_library":
                addExecutionClassLoaderHash(properties);
                add(properties, "action", stringProp("list, validate, run, publish, unload"));
                add(properties, "namespace", stringProp("Module name, e.g. otel"));
                add(properties, "source", stringProp("Trusted Groovy function definitions, required for validate/run/publish"));
                add(properties, "function", stringProp("Declared function to explicitly run"));
                Map<String, Object> arguments = prop("array", "JSON arguments for the function");
                arguments.put("items", new LinkedHashMap<>());
                add(properties, "args", arguments);
                required.add("action");
                break;
            case "read_logs":
                add(properties, "logId", stringProp("Required log correlation id. Use the same logId that was passed in the previous watch, trace, outer_watch, exec, eval, decompile, or swap tool arguments. Pass * only when you intentionally want all recent logs."));
                add(properties, "since", integerProp("Optional epoch milliseconds lower bound. Only logs whose timestamp is greater than or equal to this value are returned."));
                add(properties, "timeoutMs", integerProp("Optional wait time in milliseconds when no matching logs are currently available. Defaults to 0 and is capped at 30000."));
                add(properties, "maxLines", integerProp("Maximum log entries to return. Defaults to 100 and is capped at 500."));
                required.add("logId");
                break;
            case "delete_transformer":
                add(properties, "logId", stringProp("Optional correlation id for delete logs. Reuse this same value as read_logs.logId when needed."));
                add(properties, "uuid", stringProp("UUID of the installed transformer to remove. Use list_transformers to discover UUIDs."));
                required.add("uuid");
                break;
            case "reset":
                add(properties, "logId", stringProp("Optional correlation id for reset logs. Reuse this same value as read_logs.logId to fetch cleanup output."));
                break;
            case "list_transformers":
                add(properties, "logId", stringProp("Optional correlation id for this listing request."));
                break;
            default:
                schema.put("additionalProperties", true);
                break;
        }

        schema.put("properties", properties);
        schema.put("required", required);
        return schema;
    }

    private void addChangeTargetProperties(Map<String, Object> properties) {
        add(properties, "className", stringProp("Fully qualified class name in the host JVM. Example: com.example.UserService."));
        addClassLoaderHash(properties);
        add(properties, "method", stringProp("Target method name declared on className. Example: getUser."));
        add(properties, "paramTypes", arrayProp("Ordered Java parameter type names used to disambiguate overloaded methods. Use [] for no-arg methods. Examples: [\"java.lang.String\"], [\"int\", \"java.util.List\"]."));
    }

    private void addEngine(Map<String, Object> properties) {
        addEngine(properties, "Script language. Kotlin requires the optional plugin on the target host.", "groovy", "kotlin");
    }

    private void addEngine(Map<String, Object> properties, String description, String... engines) {
        Map<String, Object> engine = stringProp(description);
        engine.put("enum", Arrays.asList(engines));
        engine.put("default", engines[0]);
        add(properties, "engine", engine);
    }

    private void addKotlinLibraries(Map<String, Object> properties) {
        Map<String, Object> libraries = prop("object", "Kotlin only. Map source names to complete Kotlin files. "
                + "Use ASCII identifiers up to 100 characters. Include dependencies explicitly. "
                + "Files compile together with this request. Existing watches retain their compiled version.");
        libraries.put("additionalProperties", stringProp("Kotlin source, for example object tenant { fun id() = 1 }"));
        add(properties, "libraries", libraries);
    }

    private void addScriptFields(Map<String, Object> properties, String bindings) {
        addEngine(properties);
        addKotlinLibraries(properties);
        add(properties, "script", stringProp("Optional precompiled script, mutually exclusive with groovy. "
                + "Runs on the application thread. Return skip() to suppress output. "
                + "Kotlin supports leading imports, return or a final expression. ctx is ApplicationContext? when visible to the target loader, otherwise Any?. Use ctx?.getBean(name) with Spring. "
                + "Only Groovy can call published library modules. " + bindings));
    }

    private void addMaxHit(Map<String, Object> properties) {
        add(properties, "maxHit", integerProp("Uninstall automatically after this many hits. Hits below minCost and hits suppressed by skip() do not count. Omit or use 0 for the JVM default, which is 100 unless the target JVM sets -DmaxHit."));
    }

    private void addClassLoaderHash(Map<String, Object> properties) {
        add(properties, "classLoaderHash", stringProp("Optional hexadecimal ClassLoader identity hash returned by list_classloaders. Required when multiple loaded classes have the same name; the operation affects only the selected loaded class."));
    }

    private void addExecutionClassLoaderHash(Map<String, Object> properties) {
        add(properties, "classLoaderHash", stringProp("Optional hexadecimal ClassLoader identity hash returned by list_classloaders. The selected ClassLoader is used to resolve application classes. When omitted, the current Global.getClassLoader() is used."));
    }

    private Map<String, Object> objectSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        return schema;
    }

    private void add(Map<String, Object> properties, String name, Map<String, Object> property) {
        properties.put(name, property);
    }

    private Map<String, Object> stringProp(String description) {
        return prop("string", description);
    }

    private Map<String, Object> integerProp(String description) {
        return prop("integer", description);
    }

    private Map<String, Object> booleanProp(String description) {
        return prop("boolean", description);
    }

    private Map<String, Object> arrayProp(String description) {
        Map<String, Object> property = prop("array", description);
        property.put("items", stringProp("Java type name."));
        return property;
    }

    private Map<String, Object> prop(String type, String description) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", type);
        property.put("description", description);
        return property;
    }

    private Map<String, Object> callTool(JSONObject params, Object id) throws Exception {
        if (params == null) {
            return toolResult(false, "params is required", null);
        }
        String name = normalizeToolName(params.getString("name"));
        JSONObject args = params.getJSONObject("arguments");
        if (args == null) {
            args = new JSONObject();
        }

        String traceId = resolveTraceId(args, id);
        RequestUtils.initRequestCtx(traceId);
        try {
            return doCallTool(name, args, traceId);
        } finally {
            RequestUtils.clearRequestCtx();
        }
    }

    String resolveTraceId(JSONObject args, Object id) {
        String logId = args.getString("logId");
        return logId == null || logId.trim().isEmpty()
                ? (id == null ? UUID.randomUUID().toString() : String.valueOf(id))
                : logId.trim();
    }

    private Map<String, Object> doCallTool(String name, JSONObject args, String traceId) throws Exception {
        if (("watch".equals(name) || "outer_watch".equals(name))
                && (args.containsKey("ognl") || args.containsKey("variables"))) {
            return toolResult(false, "Watch no longer accepts ognl or variables. Use groovy or script with engine.", null);
        }
        switch (name) {
            case "watch":
                return swapResult(args.toJavaObject(WatchMessage.class), traceId);
            case "outer_watch":
                return swapResult(args.toJavaObject(OuterWatchMessage.class), traceId);
            case "trace":
                return swapResult(args.toJavaObject(TraceMessage.class), traceId);
            case "line_watch":
                return swapResult(args.toJavaObject(LineWatchMessage.class), traceId);
            case "monitor":
                return swapResult(args.toJavaObject(MonitorMessage.class), traceId);
            case "change_body":
                return swapResult(args.toJavaObject(ChangeBodyMessage.class), traceId);
            case "change_return_types":
                ChangeResultMessage query = args.toJavaObject(ChangeResultMessage.class);
                if ((query.getInnerMethod() == null) != (query.getInnerClassName() == null)
                        || query.getParamTypes() == null || query.getMethod() == null) {
                    return toolResult(false, "Incomplete method signature", null);
                }
                ClassTargetResolver.Resolution target = new ClassTargetResolver(Global.instrumentation)
                        .resolve(query.getClassName(), query.getClassLoaderHash());
                if (!target.isSuccess()) {
                    return toolResult(false, target.getError(), null);
                }
                return toolResult(true, "Return types", new w.core.model.ChangeResultTransformer(query)
                        .previewReturnTypes(target.getTarget().getType()));
            case "change_result":
                return swapResult(args.toJavaObject(ChangeResultMessage.class), traceId);
            case "replace_class":
                return swapResult(args.toJavaObject(ReplaceClassMessage.class), traceId);
            case "decompile":
                return swapResult(args.toJavaObject(DecompileMessage.class), traceId);
            case "find_subclasses":
                return findSubclasses(args.toJavaObject(FindSubclassesMessage.class));
            case "list_classloaders":
                return listClassLoaders(args.getString("className"));
            case "mbean":
                return mbean(args);
            case "mbean_write":
                return mbeanWrite(args);
            case "exec":
                return exec(args.toJavaObject(ExecMessage.class), traceId);
            case "eval":
                return eval(args.toJavaObject(EvalMessage.class), traceId);
            case "kotlin_plugin":
                String action = args.getString("action");
                KotlinPlugin plugin = KotlinPlugin.current();
                if (action == null || "status".equals(action)) {
                    return toolResult(true, "Kotlin support status", plugin.status());
                }
                if ("install".equals(action)) {
                    Map<String, Object> progress = plugin.install();
                    if (!Boolean.TRUE.equals(progress.get("canDownload")) && !"ready".equals(progress.get("state"))) {
                        return toolResult(false, progress.get("instructions").toString(), progress);
                    }
                    return toolResult(true, "Kotlin support " + progress.get("state"), progress);
                }
                return toolResult(false, "Expected action status or install", null);
            case "groovy_library":
                return groovyLibrary(args);
            case "read_logs":
                return readLogs(args);
            case "delete_transformer":
            case "delete":
                return delete(args.toJavaObject(DeleteMessage.class));
            case "reset":
                return reset();
            case "list_transformers":
            case "ping":
                return toolResult(true, "ok", listActiveTransformers());
            default:
                return toolResult(false, "unsupported tool: " + name, null);
        }
    }

    private Map<String, Object> swapResult(ClassTargetMessage message, String traceId) {
        message.setId(traceId);
        SwapResult result = swapper.swap(message);
        return toolResult(result.isSuccess(), result.getMessage(), result);
    }

    private Map<String, Object> exec(ExecMessage message, String traceId) {
        message.setId(traceId);
        ClassLoaderSelection selection = selectClassLoader(message.getClassLoaderHash());
        if (!selection.success) {
            return toolResult(false, selection.error, selection.candidates);
        }
        try {
            if (Engine.exec(message.getEngine()) == Engine.KOTLIN) {
                String result = stringifyResult(KotlinExec.execute(message.getBody(), selection.classLoader, message.getLibraries()));
                if (result != null) Global.info("Kotlin Exec > " + result);
                return toolResult(true, "exec success", result);
            }
            if (message.getLibraries() != null && !message.getLibraries().isEmpty()) {
                throw new IllegalArgumentException("libraries require Kotlin Exec");
            }
            ExecBundle.changeBodyAndInvoke(message.getBody(), selection.classLoader);
            return toolResult(true, "exec success", null);
        } catch (Exception e) {
            Global.error(e.toString(), e);
            return toolResult(false, e.getMessage(), e.toString());
        }
    }

    private Map<String, Object> findSubclasses(FindSubclassesMessage message) {
        if (message.getClassName() == null || message.getClassName().trim().isEmpty()) {
            return toolResult(false, "className is required", null);
        }
        String className = message.getClassName().trim();
        List<Map<String, Object>> matches = Global.findAssignableClasses(className);
        String resultMessage = matches.isEmpty() ? "no subclasses found" : "subclasses found";
        Global.info("find_subclasses " + className + ": " + resultMessage + "\n" + Global.toJson(matches));
        return toolResult(true, resultMessage, matches);
    }

    private Map<String, Object> listClassLoaders(String className) {
        try {
            ClassTargetResolver resolver = new ClassTargetResolver(Global.instrumentation);
            if (className == null || className.trim().isEmpty()) {
                List<Map<String, Object>> data = resolver.listClassLoaders().stream()
                        .map(ClassTargetResolver.ClassLoaderTarget::toMap)
                        .collect(Collectors.toList());
                return toolResult(true, data.isEmpty() ? "no classloaders found" : "classloaders found", data);
            }
            List<Map<String, Object>> data = resolver.list(className.trim()).stream()
                    .map(ClassTargetResolver.ClassTarget::toMap)
                    .collect(Collectors.toList());
            return toolResult(true, data.isEmpty() ? "class not loaded" : "classloaders found", data);
        } catch (Throwable e) {
            return toolResult(false, e.getMessage(), null);
        }
    }

    private Map<String, Object> mbean(JSONObject args) {
        try {
            String action = args.getString("action");
            if (action == null || "list".equals(action)) {
                return toolResult(true, "mbeans listed",
                        MBeanBrowser.list(args.getString("query"), args.getString("server"), args.getInteger("limit")));
            }
            if ("read".equals(action)) {
                return toolResult(true, "mbeans read", MBeanBrowser.read(args.getString("objectName"),
                        args.getList("attributes", String.class), args.getString("server"), args.getInteger("limit")));
            }
            return toolResult(false, "action must be list or read", null);
        } catch (Throwable e) {
            return mbeanFailure(e);
        }
    }

    private Map<String, Object> mbeanWrite(JSONObject args) {
        try {
            String action = args.getString("action");
            String objectName = args.getString("objectName");
            String server = args.getString("server");
            if ("set".equals(action)) {
                if (!args.containsKey("value")) {
                    return toolResult(false, "value is required for set", null);
                }
                return toolResult(true, "attribute set",
                        MBeanWriter.set(objectName, server, args.getString("attribute"), args.get("value")));
            }
            if ("invoke".equals(action)) {
                return toolResult(true, "operation invoked", MBeanWriter.invoke(objectName, server,
                        args.getString("operation"), args.getJSONArray("args"), args.getList("signature", String.class)));
            }
            return toolResult(false, "action must be set or invoke", null);
        } catch (Throwable e) {
            return mbeanFailure(e);
        }
    }

    private Map<String, Object> mbeanFailure(Throwable e) {
        boolean described = e instanceof IllegalArgumentException || e instanceof IllegalStateException;
        return toolResult(false, described ? e.getMessage() : e.toString(), null);
    }

    private Map<String, Object> groovyLibrary(JSONObject args) {
        ClassLoaderSelection selection = selectClassLoader(args.getString("classLoaderHash"));
        if (!selection.success) return toolResult(false, selection.error, selection.candidates);
        try {
            String action = args.getString("action");
            String namespace = args.getString("namespace");
            String source = args.getString("source");
            ClassLoader loader = selection.classLoader;
            Object data;
            switch (action == null ? "" : action) {
                case "list": data = GroovyLibraries.list(loader); break;
                case "validate": data = GroovyLibraries.validate(namespace, source, loader); break;
                case "run": data = GroovyLibraries.run(namespace, source, args.getString("function"), args.getJSONArray("args"), loader); break;
                case "publish": data = GroovyLibraries.publish(namespace, source, loader); break;
                case "unload": GroovyLibraries.unload(namespace); data = GroovyLibraries.list(loader); break;
                default: return toolResult(false, "Unknown library action: " + action, null);
            }
            return toolResult(true, "library " + action + " success", data);
        } catch (Throwable e) {
            java.io.StringWriter stack = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(stack));
            return toolResult(false, e.toString(), stack.toString());
        }
    }

    private Map<String, Object> eval(EvalMessage message, String traceId) {
        message.setId(traceId);
        ClassLoaderSelection selection = selectClassLoader(message.getClassLoaderHash());
        if (!selection.success) {
            return toolResult(false, selection.error, selection.candidates);
        }
        try {
            Engine language = Engine.eval(message.getEngine());
            if (message.getBody() == null || message.getBody().trim().isEmpty()) {
                throw new IllegalArgumentException("Eval body is required");
            }
            Object res = GroovyBundle.eval(message.getBody(), selection.classLoader);
            boolean shell = message.getBody().startsWith("!");
            String prompt = shell ? "$ " + message.getBody().substring(1) : language.label() + " > " + message.getBody();
            Global.info(prompt + "\n> " + res);
            return toolResult(true, "eval success", stringifyResult(res));
        } catch (Exception e) {
            Global.error(e.toString(), e);
            return toolResult(false, e.getMessage(), e.toString());
        }
    }

    private ClassLoaderSelection selectClassLoader(String classLoaderHash) {
        if (classLoaderHash == null || classLoaderHash.trim().isEmpty()) {
            return ClassLoaderSelection.success(Global.getClassLoader());
        }
        try {
            ClassTargetResolver.ClassLoaderResolution resolution =
                    new ClassTargetResolver(Global.instrumentation).resolveClassLoader(classLoaderHash);
            return resolution.isSuccess()
                    ? ClassLoaderSelection.success(resolution.getClassLoader())
                    : ClassLoaderSelection.failure(resolution.getError(), resolution.getCandidates());
        } catch (Throwable e) {
            return ClassLoaderSelection.failure(e.getMessage(), null);
        }
    }

    private static final class ClassLoaderSelection {
        private final boolean success;
        private final ClassLoader classLoader;
        private final String error;
        private final Object candidates;

        private ClassLoaderSelection(boolean success, ClassLoader classLoader,
                                     String error, Object candidates) {
            this.success = success;
            this.classLoader = classLoader;
            this.error = error;
            this.candidates = candidates;
        }

        private static ClassLoaderSelection success(ClassLoader classLoader) {
            return new ClassLoaderSelection(true, classLoader, null, null);
        }

        private static ClassLoaderSelection failure(String error, Object candidates) {
            return new ClassLoaderSelection(false, null, error, candidates);
        }
    }

    private String stringifyResult(Object result) {
        if (result == null) {
            return null;
        }
        try {
            return String.valueOf(result);
        } catch (Throwable e) {
            return result.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(result));
        }
    }

    private Map<String, Object> delete(DeleteMessage message) {
        if (message.getUuid() == null) {
            return toolResult(false, "uuid is required", null);
        }
        try {
            Global.deleteTransformer(UUID.fromString(message.getUuid()));
            return toolResult(true, "delete success", message.getUuid());
        } catch (Exception e) {
            Global.error("delete error:", e);
            return toolResult(false, e.getMessage(), e.toString());
        }
    }

    private Map<String, Object> readLogs(JSONObject args) {
        String logId = args.getString("logId");
        if (logId == null || logId.trim().isEmpty()) {
            return toolResult(false, "logId is required; pass * only when you intentionally want all recent logs", null);
        }
        logId = logId.trim();
        long since = getLong(args, "since", 0);
        long timeoutMs = getLong(args, "timeoutMs", 0);
        int maxLines = getInt(args, "maxLines", 100);
        List<Map<String, Object>> logs = Global.readLogs(logId, since, maxLines, timeoutMs);
        return toolResult(true, logs.isEmpty() ? "no logs" : "logs found", logs);
    }

    private long getLong(JSONObject args, String name, long defaultValue) {
        try {
            Long value = args.getLong(name);
            return value == null ? defaultValue : value;
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private int getInt(JSONObject args, String name, int defaultValue) {
        try {
            Integer value = args.getInteger(name);
            return value == null ? defaultValue : value;
        } catch (Exception e) {
            return defaultValue;
        }
    }

    private Map<String, Object> reset() {
        Global.reset();
        Global.info("reset finished");
        return toolResult(true, "reset success", null);
    }

    private Map<String, Map<String, List<String>>> listActiveTransformers() {
        Map<String, Map<String, List<String>>> content = new LinkedHashMap<>();
        synchronized (Global.class) {
            Global.activeTransformers.forEach((className, loaderToTransformers) -> {
                Map<String, List<String>> transformersByLoader = new LinkedHashMap<>();
                loaderToTransformers.forEach((loader, transformers) -> {
                    transformersByLoader.put(loader, transformers.stream()
                            .map(transformer -> transformer.getTraceId() + "_" + transformer.desc() + "_" + transformer.getUuid())
                            .collect(Collectors.toList()));
                });
                content.put(className, transformersByLoader);
            });
        }
        return content;
    }

    private Map<String, Object> toolResult(boolean success, String message, Object data) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("success", success);
        payload.put("message", message);
        payload.put("data", data);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("isError", !success);
        result.put("structuredContent", payload);

        List<Map<String, Object>> content = new ArrayList<>();
        Map<String, Object> text = new LinkedHashMap<>();
        text.put("type", "text");
        text.put("text", safePayloadText(payload));
        content.add(text);
        result.put("content", content);
        return result;
    }

    private String safePayloadText(Map<String, Object> payload) {
        String json = Global.toJson(payload);
        if (!json.startsWith("toJson error: ")) {
            return json;
        }

        Map<String, Object> fallback = new LinkedHashMap<>();
        fallback.put("success", payload.get("success"));
        fallback.put("message", payload.get("message"));
        fallback.put("data", String.valueOf(payload.get("data")));
        return Global.toJson(fallback);
    }

    private String normalizeToolName(String name) {
        return name == null ? "" : name.trim().toLowerCase().replace('-', '_');
    }

    private static Map<String, Object> success(Object id, Object result) {
        Map<String, Object> response = baseResponse(id);
        response.put("result", result);
        return response;
    }

    private static Map<String, Object> baseResponse(Object id) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("jsonrpc", JSONRPC);
        response.put("id", id);
        return response;
    }
}
