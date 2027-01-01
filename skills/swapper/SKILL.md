---
name: swapper
description: Attach Swapper to a running JVM and debug it by inspecting or changing bytecode, including method values and call paths, Spring beans, and controlled code execution.
---

# Swapper

Swapper attaches to a running JVM and instruments or replaces bytecode without
restarting the target program. Use it to debug method arguments and return
values, trace synchronous call paths, inspect loaded classes and Spring bean
state, and deliberately execute diagnostic code in the target JVM.

Run [swapper.sh](scripts/swapper.sh) on macOS/Linux or [swapper.cmd](scripts/swapper.cmd)
on Windows. They call the attached Swapper server directly; do not add its endpoint to an agent MCP configuration.

## Start and connect

For interactive use with Swapper 0.0.27+, run `java -jar swapper.jar --tui`
after attaching, or `java -jar swapper.jar 12345 --tui` to attach and open
the bundled client in one step. Replace 12345 with the PID. Only the terminal
client needs Node.js 22+ on PATH. The scripts below work without Node.js.

Attach `swapper.jar` to the target JVM first. Its HTTP service defaults to port
8000. Set a non-default address with `SWAPPER_URL`:

```sh
export SWAPPER_URL=http://127.0.0.1:8000/mcp
skills/swapper/scripts/swapper.sh --tools '{}'
```

The command format is exactly:

```text
swapper [option] [jsonParam]
```

`jsonParam` must be one JSON object. Quote it with single quotes so the shell
does not interpret `$1`, `$_`, or other bytecode replacement syntax.

On Windows CMD, use `skills\\swapper\\scripts\\swapper.cmd` in the same way.
The `.cmd` wrapper delegates JSON handling to the PowerShell included with supported Windows releases.

## Options

| Option | JSON parameters | Purpose |
| --- | --- | --- |
| `--tools` | `{}` | Show server-provided tool schemas. |
| `--watch` | `{"signature":"pkg.Class#method","logId":"id","printFormat":2}` | Log method arguments, return value, exception, and duration on invocation. Optional: `classLoaderHash`, `maxHit`, `minCost`, `depthForJson`, `engine`, `script`, `groovy`, `scriptOnly`. |
| `--outer-watch` | `{"signature":"pkg.Outer#method","innerSignature":"pkg.Inner#method","logId":"id"}` | Observe an inner call made from an outer method. Use `"*#method"` for an unknown/lambda inner owner. The synchronous result's `data.inspectedCalls` identifies matched source lines and outer/inner signatures; each entry also has an `outerDisplay` that maps synthetic `lambda$` methods back to their source method (e.g. `pkg.Outer#method[lambda$5]`). The call fails with "nothing was instrumented" when no call site matches. Optional: `classLoaderHash`, `maxHit`, `includeNested`, `printLvt`, `printFormat`, `engine`, `script`, `groovy`, `scriptOnly`. `includeNested` defaults to true and recursively scans nested lambdas and lambdas inside anonymous inner classes. |
| `--trace` | `{"signature":"pkg.Class#method","logId":"id"}` | Log the synchronous method-call path. A sub-call that threw shows `, exception:N` on its line. Optional: `classLoaderHash`, `maxHit`, `minCost`, `ignoreZero`, `includeNested`. |
| `--line-watch` | `{"signature":"pkg.Service#save","line":42,"maxHit":3,"logId":"line-42"}` | Capture live locals before an original source line. Optional: `engine`, `script` or legacy `groovy` (script output replaces the locals), `descriptor` (only when overloads share the line), `classLoaderHash`, `maxHit`, `printFormat`, `depthForJson`. |
| `--monitor` | `{"signature":"pkg.Class#method","duration":60,"logId":"id"}` | Count calls, exceptions and latency for `duration` seconds from now (1 to 3600, default 60), then log one summary and uninstall. Nothing is logged per call. Optional: `classLoaderHash`. |
| `--logs` | `{"logId":"id","timeoutMs":5000,"maxLines":100}` | Read logs for one diagnostic correlation ID. Optional: `since`; `timeoutMs` is at most 30000. |
| `--decompile` | `{"className":"pkg.Class","logId":"id"}` | Decompile a loaded class. The synchronous result includes source, line mapping, and `INVOKE*` call sites whose `outerSignature`/`innerSignature` can be passed to outer-watch; output is also available through `--logs`. Each invocation keeps its actual `originalLine` (-1 when absent). `decompiledLine` is best effort. Inspect calls keeps unlocated methods selectable. Overloads are displayed separately, but outer-watch matches by name. Optional: `classLoaderHash`. |
| `--find-subclasses` | `{"className":"pkg.Interface"}` | Find loaded implementations/subclasses, including classloader identity. |
| `--list-classloaders` | `{"className":"pkg.Class"}` | List loaded copies of one class and their ClassLoader identity hashes. Omit `className` to list all current ClassLoaders. |
| `--mbean` | `{"action":"read","objectName":"java.lang:type=Memory"}` | Browse JMX MBeans, read-only. `list` (default) takes an optional `query`, `read` takes `objectName` and optional `attributes`. Optional for both: `server`, `limit`. |
| `--mbean-write` | `{"action":"set","objectName":"com.zaxxer.hikari:type=PoolConfig (HikariPool-1)","attribute":"MaximumPoolSize","value":20}` | Set one attribute, or `invoke` one `operation` with optional `args` and `signature`. Needs user confirmation and cannot be undone by `--reset`. Optional: `server`, `logId`. |
| `--list` | `{}` | List active transformers and their UUIDs. |
| `--kotlin-plugin` | `{"action":"status"}` | Check target-side Kotlin support, download progress and manual installation instructions. Only use `install` on explicit user request with `SWAPPER_CONFIRM=YES`. |
| `--eval` | `{"body":"ctx.getBean(\"myBean\")","logId":"id"}` | Evaluate Groovy interactively in the target JVM. Optional: `engine`, `classLoaderHash`. For Spring, `ctx` is the detected ApplicationContext. For Groovy, prefix body with `!` only for an intentionally requested host shell command. |
| `--exec` | `{"body":"...Java source for w.Exec...","logId":"id"}` | Run Java `w.Exec` or a complete Kotlin file. Optional fields include `engine` (`janino` or `kotlin`) and `classLoaderHash`. Emit output with `Global.info(...)`. |
| `--change-return-types` | `{"className":"pkg.Class","method":"method","paramTypes":[]}` | Preview return types from class resources. Add innerClassName and innerMethod for ChangeResult. Groovy is dynamically typed and converts return values at runtime. If conversion fails or a primitive receives null, the caller gets an exception. Test before using in production. For stricter type checking, choose ASM or Javassist. |
| `--change-body` | `{"className":"pkg.Class","method":"method","paramTypes":["java.lang.String"],"body":"return \\"patched\\""}` | Replace one method body with a Groovy script (default), or Java with `engine` set to `javassist` or `asm`. Optional: `classLoaderHash`, `engine`, `logId`. |
| `--change-result` | `{"className":"pkg.Outer","method":"method","paramTypes":[],"innerClassName":"pkg.Inner","innerMethod":"call","body":"return \\"patched\\""}` | Replace/intercept a call result in an outer method with a Groovy script (default), or Java with `engine` set to `javassist` or `asm`. `classLoaderHash` selects the outer class. The synchronous result's `data.enhancedCalls` lists every replaced call site (line + outer/inner signatures); the call fails with "nothing was enhanced" when no call site matches. Optional: `classLoaderHash`, `engine`, `logId`, `includeNested`. `includeNested` defaults to true and recursively scans nested lambdas and lambdas inside anonymous inner classes so a buried inner call can be intercepted. |
| `--replace-class` | `{"className":"pkg.Class","content":"<base64 class bytes>"}` | Replace a loaded class with base64-encoded `.class` bytes. Optional: `classLoaderHash`, `logId`. |
| `--delete` | `{"uuid":"uuid","logId":"id"}` | Remove one transformer; obtain UUID from `--list`. |
| `--reset` | `{"logId":"cleanup-id"}` | Remove all Swapper transformers and retransform affected classes. |

## Watch a source line

Use `--decompile` with the same ClassLoader first. In `data.sourceLines`, choose
a group by `declaringClass`, `method`, `descriptor` and `originalLine`. Pass
`declaringClass#method` as `signature` and `originalLine` as `line` to
`--line-watch` (MCP `line_watch`). Use the binary name for inner classes and
the actual synthetic method for a lambda. The line normally selects the
overload by itself. Pass `descriptor` only when overloads share one source
line; otherwise every overload containing the line is watched.
All entries in `decompiledLines` choose the same probe. One displayed row
can represent multiple groups. The legacy `lineMapping` keeps one
representative row per actual line. If `mappingWarning` reports overflow,
use manual entry. Read snapshots with `--logs` and the same `logId`.

The probe runs on the application thread without a debugger pause. It
requires LineNumberTable and LocalVariableTable (`javac -g`). It reads live
variables, including receiver and parameters where available, before the
line executes. A declaration on the line may have no value yet. Loops
and duplicated finally paths can hit repeatedly. Agent prologues may own
the first line. Kotlin inline lines can be synthetic. Avoid hot paths and
sensitive data. Variables are rendered as in watch: `toString()` (1, default)
or JSON (2, `depthForJson` 1–5, default 3), so getters and `toString()` run on
the application thread. The receiver is only shown as `Class@hash`. Pass
`groovy` to log only a computed value instead of the variables, e.g. `"groovy":"locals.order.items.size()"`; see below. Use `--delete` to stop early.

## Select a ClassLoader

The same fully qualified class name can be loaded by multiple ClassLoaders.
Before targeting such a class, list its loaded copies and copy the returned
hexadecimal `classLoaderHash` into the class-targeting operation:

```sh
skills/swapper/scripts/swapper.sh --list-classloaders '{"className":"com.example.OrderService"}'

skills/swapper/scripts/swapper.sh --watch '{
  "signature":"com.example.OrderService#placeOrder",
  "classLoaderHash":"4a1b2c3d",
  "logId":"order-watch-001"
}'
```

`classLoaderHash` is optional when only one loaded class has the requested
name, but required when multiple loaded copies have that name. It selects the
target for `--watch`, `--outer-watch`, `--trace`, `--line-watch`, `--monitor`, `--change-body`,
`--change-result`, `--replace-class`, `--decompile`, `--exec`, and `--eval`.

For `--exec`, the selected ClassLoader is used to resolve application classes
while compiling and running Java or Kotlin. For `--eval`, each selected ClassLoader
has an isolated Groovy engine and interactive binding: variables persist across
calls using the same loader but are not shared across loaders. When
`classLoaderHash` is omitted, both commands use the current
`Global.getClassLoader()`. Agent APIs including `w.Global`, `w.util.*`,
`w.core.*`, and `w.web.message.*` remain visible to both commands even when the
selected application ClassLoader cannot load the agent jar directly.

## Use Kotlin with Exec and Watch

Use `"engine":"kotlin"` with `body` for Exec or `script` for Watch, OuterWatch and LineWatch. Exec defaults to Janino. Watch defaults to Groovy. For Watch use either `script` or the legacy Groovy field `groovy`. If Kotlin support is missing, explain that the matching release jar is needed on the target host. Call `kotlin_plugin` with `{"action":"status"}` and show its exact `command` (wget) and `archive` path. Run commands as the target JVM user. Offline users copy the matching `swapper-kotlin.jar` to that path. The next use verifies and extracts it locally. The Web UI offers **Download Kotlin support**. Do not start network downloads without an explicit request. After an authorized `install`, poll status until ready or failed, reporting any error. Unpaired source builds use `./mvnw -f plugins/kotlin/pom.xml package`. A leading `!` means Kotlin negation, so switching to Groovy can change behavior.

Each Kotlin Exec and Watch installation compiles once in a separate process. Exec takes a complete file with a public top-level `fun exec()` without parameters or injected bindings. Each run is independent. Non-null, non-Unit results are returned as text. For Watch write Kotlin function bodies with optional leading imports, returning the last expression or using `return`. When the target loader can load Spring ApplicationContext, use `ctx?.getBean("myBean")`. Otherwise `ctx` is `Any?`. Other bindings include `mdc: Map<String, String>` and `classLoader: ClassLoader?`. Published Groovy libraries are specific to Groovy. Use safe casts for application types. The compiler reads Spring Boot nested directories and STORED libraries directly and reuses the visible host Kotlin stdlib. Reinstall older plugins if `plugins/swapper-classpath.jar` is missing. For loaders that hide their paths, supplement them with `-Dswapper.kotlin.classpath=...`.

Watch bindings and hit limits follow the descriptions below. Access map entries by key, e.g. `locals["orderId"]`. Each hit runs synchronously on the application thread. Return `skip()` to suppress output.

```json
{"engine":"kotlin","body":"fun exec() = listOf(1, 2, 3).sum()"}
```

```json
{"signature":"pkg.Service#run","engine":"kotlin","script":"if (cost < 100L) skip() else result","scriptOnly":true,"logId":"slow","maxHit":3}
```

### Kotlin source libraries

In **Library → Kotlin**, save a complete Kotlin file locally, then select it in Kotlin Exec, Watch, OuterWatch or LineWatch. The browser stores sources for the current origin. Only selected files are sent. Select all dependencies too. A file name identifies diagnostics, while Kotlin declarations define the names you call. Pass bindings such as `ctx` or `args` explicitly. An `object` can be shared by concurrent hits on one watch, so keep request data local.

For MCP, pass `libraries` as a map of names to source strings. In the TUI paste that map into the Kotlin libraries JSON field. Names use up to 100 ASCII letters, digits or underscores and cannot start with a digit. The following Exec request returns 43.

```json
{"engine":"kotlin","libraries":{"tenant":"object tenant { fun <T> run(id: Long, block: (Long) -> T): T = block(id) }"},"body":"fun exec() = tenant.run(42L) { it + 1 }"}
```

For Watch use `script` instead of `body`, for example `tenant.run(42L) { result }`. Each installation compiles a snapshot with the script in a single compiler process. Changes or deletions affect future requests only. Reinstall a watch to update it. Only use trusted code.

## Use Groovy with watch

Use `groovy` for custom diagnostics. The agent compiles the
script at installation against the selected target loader. Each qualifying exit
runs synchronously on the application thread with a fresh script and binding.
There is no interactive eval state or shell prefix. Static fields and live
objects can still be shared. Use trusted, read-only scripts and avoid blocking.

```json
{
  "signature": "com.example.OrderService#createOrder",
  "logId": "order-groovy",
  "groovy": "if (!error && cost < 100) return skip(); return [id: args[0]?.id, ms: cost, failure: error?.message]",
  "scriptOnly": true,
  "printFormat": 2
}
```

For watch and outer-watch, bindings include `target` (this or null), `args`,
`result`, `error` and `cost` in milliseconds. Both tools bind `ctx` (detected Spring ApplicationContext or null)
and `mdc` (a copy of the current thread's SLF4J MDC at exit, or an empty map).
Of these two, only outer-watch with `printLvt: true` binds `locals`, including in script-only
mode. It maps in-scope names to values captured before the inner call, or is
empty without usable debug info. Object values are live references.
Line-watch scripts run before the line and bind `locals` (all live variables,
including parameters), `target`, `line`, `ctx` and `mdc`; `args`, `result`,
`error` and `cost` are not bound. Only the script result is logged, as with
`scriptOnly`, which line-watch does not accept.
For outer-watch, `target` is the enclosing receiver, `line` is the
call site and the remaining values describe the inner call. Output is appended
by default. With `scriptOnly: true` only the script output or script error is
logged, without the normal `groovy:` result prefix. Errors keep `groovy error:`.
Both modes print String and GString verbatim, even with JSON selected. Other
values follow `printFormat` and `depthForJson`. Returning null logs null.
Returning `skip()` suppresses the hit log without consuming the default or explicit maxHit quota. Watch
callbacks triggered by a running script on the same thread are suppressed.

## Manage Groovy function libraries

Use the Web UI Library tab, TUI GroovyLibrary action, or the MCP
`groovy_library` tool. The registry lives in the current target JVM's memory;
the Web UI keeps a copy of each module in the browser so it can be published
again after a restart. The source contains Groovy method
definitions, not a script body to execute automatically. Only use trusted code.
Validate compiles against the chosen classloader without invoking functions.
Groovy compilation is not a security sandbox (compiler extensions may execute code).

Example tool arguments to validate or publish a draft (change `action`):

```json
{"action":"publish","namespace":"demo","source":"def add(a,b) { a+b }; def threadName() { Thread.currentThread().name }"}
```

Use action `run` with the same draft plus `function: "add", args: [2,3]`.
The result includes value (safe text), type and elapsedMs; compilation/runtime
errors include an exception stack. Run is explicit and may have side effects.
The HTTP request thread is not the observed business thread.
Use `list` to retrieve sources, versions, available methods for the
selected classloader. `unload` takes the namespace and fails, listing the
transformers, while an active Watch or replacement script uses the module
(directly or through another module). Delete those transformers first.
`classLoaderHash` follows the same rules as Eval. Reload with `publish`; the old
version stays active if a previously working classloader cannot compile the
new one. Already-started script invocations keep their version. The current
version of the module is passed into each new Eval, Watch or Groovy replacement
binding, without carrying per-invocation Script state forward.

In an Eval or Watch script, call `demo.add(2,3)`. Use normal Groovy
expressions, e.g. `return [thread: demo.threadName()]`. Module identifiers cannot shadow reserved invocation variables.

Example sources are under `examples/groovy-libraries`: Demo, OTEL
(`Span.current()` from the target's OpenTelemetry API) and HTTP request
(`RequestContextHolder` from the target's Spring Web). The latter two require
the relevant target dependencies; a draft Run may return null because there
is no active span/request on the management thread. Observe a real application
hit to verify its context. In the Web UI choose an example, then Publish; call the registered function explicitly from the Watch Groovy script.

## Use Groovy for replacements

Legacy change requests accept numeric `mode` (0 Javassist, 1 ASM, 2 Groovy). If both fields are sent they must agree. `--exec` defaults to `janino` and ignores legacy `mode`.

`--change-body` and `--change-result` default to `engine: "groovy"`, a plain Groovy
script in `body` without enclosing Java braces. For a Java body always pass
`engine` explicitly (`javassist` or `asm`). Java syntax such as `$1` or
`$proceed()` installs as Groovy but fails when the method is called. Use these operations only for intentional
changes to live behavior. The script is compiled at installation and runs on
the calling thread with a fresh binding. Uncaught errors propagate to the
caller; there is no automatic retry. Keep the transformer UUID for deletion.
The compiled script class is
named `SwapperReplacement_<UUID without dashes>`, so it can be decompiled by name.

Change-body replaces the entire method. In both Java modes `$1`, `$2`, ... are
the method arguments, while `$_` and `$proceed()` exist only in change-result.
In Groovy it binds `target` (this or null for
static methods), `args`, `ctx` and `mdc`. Use the declared parameter types to
select the overload. The original body does not run.

```json
{"className":"demo.Pricing","method":"price","paramTypes":["int"],"engine":"groovy","body":"return args[0] * 10"}
```

Change-result binds the inner receiver as `target` (null for static calls),
the inner arguments as `args`, plus `ctx`, `mdc` and `proceed()`. Returning
directly skips the original call. To invoke it, optionally edit elements of
`args` using compatible types, then call `proceed()` as many times as needed.
Each call invokes the original method with the current arguments. Consider
side effects before calling repeatedly; retries are explicit script logic.
Use a local variable for the result. The outer method continues normally.
Requires Java 7+ outer class files. Constructor calls cannot be replaced.

```json
{"className":"demo.Cart","method":"total","paramTypes":[],"innerClassName":"demo.Pricing","innerMethod":"price","engine":"groovy","body":"if (args[0] == 0) return 0; def price = proceed(); return price + 1"}
```

Return a value compatible with the declared type. Void calls discard script
results. A null primitive result raises an error. Calling the patched method
again from its own replacement can cause recursion.

## Asynchronous watch workflow

Always give `watch`, `outer-watch`, `line-watch`, `trace`, and `monitor` a unique `logId`. Installation
is synchronous, but method-hit output arrives later when traffic reaches the
target code. `watch`, `outer-watch`, `line-watch`, and `trace` uninstall themselves after `maxHit`
hits: 100 by default, or `-DmaxHit` when set on the target JVM. Pass a larger
`maxHit` when the hit you need is rare on a busy method, or filter with `minCost`.

```sh
skills/swapper/scripts/swapper.sh --watch '{
  "signature":"com.example.OrderService#placeOrder",
  "logId":"order-watch-001",
  "printFormat":2,
  "depthForJson":3
}'

# Trigger the request in the target service, then wait for only this watch's logs.
skills/swapper/scripts/swapper.sh --logs '{"logId":"order-watch-001","timeoutMs":5000,"maxLines":100}'
```

For a Spring bean inspection, use a read-only Groovy expression first:

```sh
skills/swapper/scripts/swapper.sh --eval '{"logId":"bean-001","body":"ctx.getBean(\"orderService\")"}'
skills/swapper/scripts/swapper.sh --logs '{"logId":"bean-001","timeoutMs":1000}'
```

## Measure a method with monitor

Use `--monitor` for how often a method runs, how often it fails and how slow it
is overall. Use `--watch` for the values of single calls and `--trace` for where
one call spends its time. Monitor only observes real traffic; it sends no requests.

```sh
skills/swapper/scripts/swapper.sh --monitor '{
  "signature":"com.example.OrderService#placeOrder",
  "duration":60,
  "logId":"order-monitor-001"
}'

# The command returns once installed. Read the summary after the window ends.
# timeoutMs is at most 30000, so wait for longer windows before calling this.
skills/swapper/scripts/swapper.sh --logs '{"logId":"order-monitor-001","timeoutMs":30000}'
```

```text
Monitor com.example.OrderService#placeOrder, window: 60.0s
calls: 1200, success: 1188, exception: 12 (1.00%), qps: 20.00, unfinished: 3
cost: min 2.104ms, avg 18.230ms, max 940.511ms
latency percentile (approx, within 1.6%): p50 11.141ms, p95 52.429ms, p99 310.378ms
```

- Only calls that start and finish inside the window are counted. Calls still
  running at the end are `unfinished` and are not in the latency figures, so a
  high number means the real latency is worse than shown.
- Overloads are aggregated, and every recursive call is counted.
- For async methods the cost ends when the method returns, not when its future completes.
- `--delete` or `--reset` ends the window early and still logs the summary.

## Read MBeans

Requires Swapper 0.0.28+ in the target JVM. Use `--mbean` first for questions about memory, threads, GC, connection pools
or other metrics the application already publishes through JMX. It installs
nothing, changes nothing and needs no confirmation or cleanup. The result is
returned directly, so there is no `--logs` step.

```sh
# Find names. A query with a colon is an ObjectName pattern, anything else is searched as text.
skills/swapper/scripts/swapper.sh --mbean '{"query":"hikari"}'

# Read everything, or only some attributes of every match.
skills/swapper/scripts/swapper.sh --mbean '{"action":"read","objectName":"java.lang:type=Threading"}'
skills/swapper/scripts/swapper.sh --mbean '{"action":"read","objectName":"java.lang:type=GarbageCollector,*","attributes":["CollectionCount","CollectionTime"]}'
```

| Question | `objectName` |
| --- | --- |
| Heap and non-heap usage | `java.lang:type=Memory` |
| One memory pool | `java.lang:type=MemoryPool,*` |
| Thread counts | `java.lang:type=Threading` |
| GC count and time | `java.lang:type=GarbageCollector,*` |
| CPU and system load | `java.lang:type=OperatingSystem` |
| HikariCP pools | `com.zaxxer.hikari:*` (only with `registerMbeans=true`) |
| Tomcat thread pools | `*:type=ThreadPool,*` (Spring Boot needs `server.tomcat.mbeanregistry.enabled=true`) |

- `list` returns 200 names by default and `read` 50 MBeans. `truncated` and
  `matched` tell when more matched. Narrow the query or raise `limit`.
- An attribute with `error` could not be read, for example an unsupported
  threshold. An attribute with neither `value` nor `error` is null.
- Counters are totals since startup. Read twice to get a rate.
- Integers above 2^53 and NaN are returned as text.
- Values that look like passwords or tokens are shown as `******`.
- Application servers can register their own MBeanServer. All of them are
  searched. Pass `server` from the result to select one.

## Change an MBean

`--mbean-write` sets an attribute or invokes an operation of the live
application. Read the MBean first: attributes with `"editable":true` and
operations with `"invokable":true` are supported. Show the user the exact
MBean, the current and the new value or the arguments, and wait for
confirmation before running it with `SWAPPER_CONFIRM=YES`.

```sh
SWAPPER_CONFIRM=YES skills/swapper/scripts/swapper.sh --mbean-write '{"action":"set","objectName":"com.zaxxer.hikari:type=PoolConfig (HikariPool-1)","attribute":"MaximumPoolSize","value":20}'
SWAPPER_CONFIRM=YES skills/swapper/scripts/swapper.sh --mbean-write '{"action":"invoke","objectName":"com.zaxxer.hikari:type=Pool (HikariPool-1)","operation":"softEvictConnections"}'
SWAPPER_CONFIRM=YES skills/swapper/scripts/swapper.sh --mbean-write '{"action":"invoke","objectName":"java.util.logging:type=Logging","operation":"setLoggerLevel","args":["com.example","FINE"]}'
```

- `set` returns `previous` and the `attribute` read back afterwards. The
  application may cap or ignore a value, so report the value read back.
  To restore the old value, set `previous` again.
- `--reset` and `--delete` only undo bytecode changes, never these.
- `objectName` is one exact name, patterns are rejected.
- `invoke` waits for the operation and cannot be cancelled. Heap dumps, GC and
  similar operations pause the application.
- Pass `signature` with the `parameters[].type` values only when the error says
  that several overloads match.
- Values containing the mask `******` are rejected. Ask the user for the real
  credential instead of copying a value that was read.
- Maps and other complex types need `--eval`.
- Each attempt is logged under `logId`, with credentials masked.

## Safety and cleanup

`--change-body`, `--change-result`, `--replace-class`, `--exec`, `--eval`, and
`--mbean-write` can change runtime behavior or execute code. Before any of them, explain the
exact effect and ask the user to confirm. After confirmation, prefix the call
with `SWAPPER_CONFIRM=YES`; the script rejects a write operation otherwise. The library wrapper `--groovy-library` also requires this flag because its actions may compile, execute or modify registered code.

When debugging ends, always clean up active instrumentation, even when the
investigation did not modify behavior:

```sh
skills/swapper/scripts/swapper.sh --list '{}'
skills/swapper/scripts/swapper.sh --reset '{"logId":"debug-cleanup-001"}'
skills/swapper/scripts/swapper.sh --logs '{"logId":"debug-cleanup-001","timeoutMs":1000}'
```

Use `--delete` instead when the user explicitly wants to retain other active
diagnostics and only remove a known transformer.
