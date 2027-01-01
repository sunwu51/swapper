# JVM ByteSwap Tool
![logo](sw-ico.png)

![actions](https://github.com/sunwu51/JVMByteSwapTool/actions/workflows/main.yml/badge.svg)

A tool that can hot swap the class byte code while jvm is running. Very suitable for `SpringBoot framework`.

Based on the jvm instrumentation tech, ASM, javassist and JVMTI.

<p align="center">
  <img src="assets/architecture.svg" alt="swapper architecture" width="100%" />
</p>

<p align="center">
  <a href="https://nanollm-assets.wuyao.org/jvmbyteswaptool/how-it-works.mp4">
    <img src="https://nanollm-assets.wuyao.org/jvmbyteswaptool/swap-loop.gif" alt="How swapper works (90s video)" width="100%" />
  </a>
  <br />
  <sub>▶ Click to watch <b>How swapper works</b> (90s video)</sub>
</p>

## Try it in your browser

[Open the live playground](https://sunwu51.github.io/swapper/).

Run Alpine Linux, Spring Boot and Swapper inside your browser. Follow the attach process in the collapsible webshell, then use the live Web UI alongside it. No local JDK installation required. Use recent Chrome or Edge; the first startup may take several minutes.

# Usage
Download `swapper.jar` from the [release](https://github.com/sunwu51/JVMByteSwapTool/releases) page.

Make sure you have a JDK >= 1.8.
```bash
$ java -jar swapper.jar

// All of the java processes will be listed
// Choose the pid you want to attach
// Then the backend service will start
```

If you want to change the HTTP server port or WebSocket port:
```bash
$ java -jar -Dw_http_port=9999 -Dw_ws_port=19999 swapper.jar
```

## Web UI
After `swapper.jar` starts, visit `http://localhost:8000` and use the Web UI.

![image](https://i.imgur.com/WSKkrxX.png)


Now you can enjoy the functionalities of swapper tool.

For example, `Watch` some methods. Trigger this method, and then the params and return value and execution time cost will be printed. 

![image](https://i.imgur.com/RaEZ1w5.png)

It's `Watch` one of the functions provided by swapper tool.

Get more functions and details from the [wiki](https://github.com/sunwu51/JVMByteSwapTool/wiki).

## Terminal UI

Starting with 0.0.27, `swapper.jar` includes the Ink client. Install **Node.js 22 or later** on the machine running the terminal. The agent and Web UI do not need Node.js. No global npm install or separate TUI download is required.

To attach and open the terminal in one command, replace `12345` with the target JVM PID.

```sh
java -jar swapper.jar 12345 --tui
```

For an already attached JVM, run one of the following commands. The default address is `http://127.0.0.1:8000`.

```sh
java -jar swapper.jar --tui
java -jar swapper.jar --tui http://127.0.0.1:9999
```

The launcher runs the bundled script with `node` and removes the temporary copy on exit. To use Node.js directly, extract the script from the same JAR as the agent. Repeat this step after upgrading.

```sh
jar xf swapper.jar tui/swapper.mjs
node tui/swapper.mjs http://127.0.0.1:8000
```

Use an interactive terminal of at least 80 × 23. Click a tool or press Ctrl+P / Ctrl+N to switch. Tab moves between fields. Click the action button or press Ctrl+S, then confirm with Y. Scroll over Events or press Ctrl+G and use the arrow keys. Ctrl+C exits the client. Installed watches remain active until removed or their hit limit is reached.

![Swapper terminal with a Watch script and live Spring Boot method results](assets/tui.png)

## MCP tools
The attached JVM serves MCP over HTTP at `http://localhost:8000/mcp` (JSON-RPC 2.0, `POST`). The Web UI and TUI use the same endpoint.

```bash
$ curl -X POST http://localhost:8000/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc": "2.0", "id": 1, "method": "tools/call",
  "params": {"name": "watch", "arguments": {"signature": "com.example.UserService#getUser", "logId": "w1"}}
}'
```

Call `tools/list` for the full schemas. Parameters in **bold** are required. Two optional parameters are shared by many tools:

- `logId` tags the logs of a call, so that `read_logs` can fetch them later.
- `classLoaderHash` selects a ClassLoader returned by `list_classloaders`. It is needed when several loaded classes have the same name.

### Observe

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `watch` | Log arguments, result, exception and cost of a method | **`signature`** (`pkg.Class#method`), `minCost` (ms), `printFormat` (1 toString, default; 2 JSON), `depthForJson` (default 3), `engine`, `script`, `groovy`, `scriptOnly`, `maxHit`, `logId`, `classLoaderHash` |
| `outer_watch` | Log calls to an inner method made inside an outer method | **`signature`**, **`innerSignature`** (`*#method` matches any owner), `printFormat`, `depthForJson`, `includeNested` (default true), `printLvt` (capture local variables), `engine`, `script`, `groovy`, `scriptOnly`, `maxHit`, `logId`, `classLoaderHash` |
| `line_watch` | Read live locals before a source line | **`signature`**, **`line`**, `descriptor`, `engine`, `script`, `groovy`, `printFormat`, `depthForJson`, `maxHit`, `logId`, `classLoaderHash` |
| `trace` | Log the cost of each call made inside a method | **`signature`**, `minCost`, `ignoreZero`, `includeNested` (default true), `maxHit`, `logId`, `classLoaderHash` |
| `monitor` | Count calls, exceptions, QPS and latency (min/avg/max, P50/P95/P99) of a method for a fixed time, then log one summary and uninstall | **`signature`**, `duration` (seconds, default 60, max 3600), `logId`, `classLoaderHash` |
| `mbean` | Browse JMX MBeans, read-only: memory, threads, GC, connection pools and other published metrics | `action` (`list`, default; `read`), `query` (ObjectName pattern or text, for `list`), `objectName` (required for `read`, may be a pattern), `attributes`, `server`, `limit` |

`mbean` answers directly. Hits of the other tools are asynchronous. Read them with `read_logs`. `watch`, `outer_watch` and `trace` uninstall themselves after `maxHit` hits. When omitted, the default is 100, or the value of `-DmaxHit` in the target JVM.

### Change

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `change_body` | Replace a whole method body | **`className`**, **`method`**, **`paramTypes`** (`[]` for no arguments), **`body`**, `engine`, `logId`, `classLoaderHash` |
| `change_result` | Replace the result of a call made inside a method | **`className`**, **`method`**, **`paramTypes`**, **`innerClassName`** (`*` matches any owner), **`innerMethod`**, **`body`**, `engine`, `includeNested` (default true), `logId`, `classLoaderHash` |
| `replace_class` | Replace a loaded class | **`className`**, **`content`** (base64 of the `.class` file), `logId`, `classLoaderHash` |
| `mbean_write` | Set an MBean attribute or invoke an operation. `reset` cannot undo it | **`action`** (`set` or `invoke`), **`objectName`**, `attribute` and `value` (for `set`), `operation`, `args` and `signature` (for `invoke`), `server`, `logId` |

`engine` selects the language of `body`:

| `engine` | Engine | `body` |
| --- | --- | --- |
| `groovy` (default) | Groovy | A script using `target`, `args`, `ctx` and `mdc`. In `change_result`, `proceed()` calls the original. |
| `asm` | ASM | Java source. In `change_body` it is the method body, where `$1`, `$2`, ... are the arguments, in `change_result` use `$1`, `$_` and `$proceed()`. |
| `javassist` | Javassist | Java source, with the same `$` variables. |

Always pass `engine` when `body` is Java. Uncaught errors in a Groovy script propagate to the application.

Legacy numeric `mode` still works for both changes (0 Javassist, 1 ASM, 2 Groovy). If both fields are present they must agree. `exec` defaults to `engine: "janino"` and ignores its old reserved `mode`.

### Execute

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `eval` | Evaluate Groovy with persistent bindings per ClassLoader. Groovy accepts `!` for shell commands | **`body`**, `engine`, `logId`, `classLoaderHash` |
| `exec` | Run Java `w.Exec` (Janino) or a Kotlin file | **`body`** (complete source), `engine`, `logId`, `classLoaderHash` |
| `groovy_library` | Manage Groovy functions shared by scripts | **`action`**, `namespace`, `source`, `function`, `args`, `classLoaderHash` |

`groovy_library` actions:

| `action` | Effect | Also needs |
| --- | --- | --- |
| `list` | List registered modules | |
| `validate` | Compile only | `namespace`, `source` |
| `run` | Run one function without registering the module | `namespace`, `source`, `function`, optional `args` |
| `publish` | Register or replace a module | `namespace`, `source` |
| `unload` | Remove a module. Refused while an active script uses it. | `namespace` |

Groovy scripts in `eval`, `watch`, `outer_watch`, `line_watch`, `change_body` and `change_result` can call published functions such as `demo.add(1, 2)`. Modules are kept in the memory of the target JVM.

### Optional Kotlin engine

Each new release pairs `swapper.jar` with an optional `swapper-kotlin.jar` (~63 MiB). Selecting Kotlin checks local status only. Click **Download Kotlin support** to have the target JVM download its matching GitHub release. The UI shows transferred bytes, percentage, SHA-256 verification and installation. Retry failed downloads from the same panel.

For manual setup call the MCP tool `kotlin_plugin` with `{"action":"status"}`. Run the returned `command` (wget) on the target host as the JVM user, or copy the matching jar to `archive` offline. The next Kotlin call verifies and extracts it locally. When explicitly requested, `{"action":"install"}` starts installation. Poll status for progress. TUI users can use KotlinPlugin.

The default location is `~/.swapper/plugins/kotlin/2.4.21/v<Swapper version>/`. Override the base with `-Dswapper.kotlin.dir=/path/to/jars`. Existing unpacked plugin directories still work. For source builds without a pinned companion hash, install with `./mvnw -f plugins/kotlin/pom.xml package`. Test with `./mvnw -Dswapper.test.kotlin=true test`.

Select Kotlin in the Web UI or TUI, or pass these MCP arguments for `exec` and `watch` respectively.

```json
{"engine":"kotlin","body":"fun exec() = listOf(1, 2, 3).sum()"}
```

```json
{"signature":"pkg.Service#run","engine":"kotlin","script":"if (cost < 100L) skip() else result","scriptOnly":true}
```

Each Kotlin Exec and each Watch installation starts a compiler process on the target host (45 s timeout, 512 MiB heap limit). The target JVM loads the standard library and compiled code. Watch hits run the compiled function synchronously. Kotlin Exec accepts a complete file with a public top-level zero-argument `fun exec()`. It has no injected bindings. Each run is independent and returns non-null, non-Unit results as text. Watch scripts get fresh bindings per hit. Use leading imports on separate lines and a final expression or `return`. Kotlin interprets `!` as negation. The legacy `groovy` field is an alternative to `script` for Groovy.

Kotlin Watch exposes `ctx` as `ApplicationContext?` when the target loader can load the Spring interface (use `ctx?.getBean("myBean")`), otherwise as `Any?`, `mdc` as `Map<String, String>` and the selected `classLoader`. Watch and OuterWatch also expose `target`, `args`, `result`, `error` and `cost` in milliseconds. OuterWatch adds `line` and, with `printLvt`, `locals`. LineWatch exposes `target`, `line` and `locals` and prints just the result. Use `locals["order"] as? Order` for a typed local. For Groovy and Kotlin, returning `skip()` suppresses output without consuming the default or custom `maxHit` limit.

The compiler uses the target JVM's Java executable by default. Set `-Dswapper.kotlin.java=/path/to/java` to select another JDK. The agent sends an ordered classpath to the compiler plugin, including target loader directories, ordinary JARs, Spring Boot nested roots and the agent API. Nested JARs must be STORED. Scripts reuse the target Kotlin standard library when visible, otherwise they use the plugin standard library. Reinstall older plugins to include `plugins/swapper-classpath.jar`. For custom loaders, use `-Dswapper.kotlin.classpath=...` to supplement missing paths using the platform path separator. The selected loader must resolve those classes at runtime.

### Kotlin source libraries

In **Library → Kotlin**, save a complete Kotlin file locally, then select it in Kotlin Exec, Watch, OuterWatch or LineWatch. The browser stores sources for the current origin. Only selected files are sent. Select all dependencies too. A file name identifies diagnostics, while Kotlin declarations define the names you call. Pass bindings such as `ctx` or `args` explicitly. An `object` can be shared by concurrent hits on one watch, so keep request data local.

For MCP, pass `libraries` as a map of names to source strings. In the TUI paste that map into the Kotlin libraries JSON field. Names use up to 100 ASCII letters, digits or underscores and cannot start with a digit. The following Exec request returns 43.

```json
{"engine":"kotlin","libraries":{"tenant":"object tenant { fun <T> run(id: Long, block: (Long) -> T): T = block(id) }"},"body":"fun exec() = tenant.run(42L) { it + 1 }"}
```

For Watch use `script` instead of `body`, for example `tenant.run(42L) { result }`. Each installation compiles a snapshot with the script in a single compiler process. Changes or deletions affect future requests only. Reinstall a watch to update it. Only use trusted code.

### Inspect

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `decompile` | Decompile a loaded class | **`className`**, `logId`, `classLoaderHash` |
| `find_subclasses` | Find loaded subclasses and implementations | **`className`**, `logId` |
| `list_classloaders` | List ClassLoaders | `className` (only those that loaded this class) |
| `read_logs` | Read logs | **`logId`** (`*` for all), `since` (epoch ms), `timeoutMs` (default 0, max 30000), `maxLines` (default 100, max 500) |

### Manage

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `list_transformers` | List active changes and their UUIDs | `logId` |
| `delete_transformer` | Remove one and restore its classes | **`uuid`**, `logId` |
| `reset` | Remove all and restore every class | `logId` |
