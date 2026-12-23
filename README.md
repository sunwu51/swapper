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

## TUI CLI
You can use the TUI client in the same way as the Web UI.

Install it from npm:
```bash
$ npm i -g jbs-client
$ jbs-client
```

Or download the standalone binary for your platform from the [swapper-tui releases](https://github.com/sunwu51/swapper-tui/releases), then run:
```bash
$ jbs-client
```

The interaction flow is consistent with the Web UI.

![img](https://i.imgur.com/5HTimiI.png)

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
| `watch` | Log arguments, result, exception and cost of a method | **`signature`** (`pkg.Class#method`), `minCost` (ms), `printFormat` (1 toString, default; 2 JSON), `depthForJson` (default 3), `groovy`, `scriptOnly`, `maxHit`, `logId`, `classLoaderHash` |
| `outer_watch` | Log calls to an inner method made inside an outer method | **`signature`**, **`innerSignature`** (`*#method` matches any owner), `printFormat`, `depthForJson`, `includeNested` (default true), `printLvt` (capture local variables), `groovy`, `scriptOnly`, `maxHit`, `logId`, `classLoaderHash` |
| `trace` | Log the cost of each call made inside a method | **`signature`**, `minCost`, `ignoreZero`, `includeNested` (default true), `maxHit`, `logId`, `classLoaderHash` |
| `monitor` | Count calls, exceptions, QPS and latency (min/avg/max, P50/P95/P99) of a method for a fixed time, then log one summary and uninstall | **`signature`**, `duration` (seconds, default 60, max 3600), `logId`, `classLoaderHash` |

Hits are asynchronous. Read them with `read_logs`. `watch`, `outer_watch` and `trace` uninstall themselves after `maxHit` hits. When omitted, the default is 100, or the value of `-DmaxHit` in the target JVM.

### Change

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `change_body` | Replace a whole method body | **`className`**, **`method`**, **`paramTypes`** (`[]` for no arguments), **`body`**, `mode`, `logId`, `classLoaderHash` |
| `change_result` | Replace the result of a call made inside a method | **`className`**, **`method`**, **`paramTypes`**, **`innerClassName`** (`*` matches any owner), **`innerMethod`**, **`body`**, `mode`, `includeNested` (default true), `logId`, `classLoaderHash` |
| `replace_class` | Replace a loaded class | **`className`**, **`content`** (base64 of the `.class` file), `logId`, `classLoaderHash` |

`mode` selects the language of `body`:

| `mode` | Engine | `body` |
| --- | --- | --- |
| `2` (default) | Groovy | A script using `target`, `args`, `ctx` and `mdc`. In `change_result`, `proceed()` calls the original. |
| `1` | ASM | Java source. In `change_body` it is the method body, where `$1`, `$2`, ... are the arguments, in `change_result` use `$1`, `$_` and `$proceed()`. |
| `0` | Javassist | Java source, with the same `$` variables. |

Always pass `mode` when `body` is Java. Uncaught errors in a Groovy script propagate to the application.

### Execute

| Tool | Purpose | Parameters |
| --- | --- | --- |
| `eval` | Run Groovy, or a shell command when prefixed with `!` | **`body`**, `logId`, `classLoaderHash` |
| `exec` | Compile and run the Java class `w.Exec` | **`body`** (full class source), `logId`, `classLoaderHash` |
| `groovy_library` | Manage Groovy functions shared by scripts | **`action`**, `namespace`, `source`, `function`, `args`, `classLoaderHash` |

`groovy_library` actions:

| `action` | Effect | Also needs |
| --- | --- | --- |
| `list` | List registered modules | |
| `validate` | Compile only | `namespace`, `source` |
| `run` | Run one function without registering the module | `namespace`, `source`, `function`, optional `args` |
| `publish` | Register or replace a module | `namespace`, `source` |
| `unload` | Remove a module. Refused while an active script uses it. | `namespace` |

Published functions can be called by name, e.g. `demo.add(1, 2)`, in `eval`, `watch`, `outer_watch`, and Groovy `change_body` and `change_result`. Modules are kept in the memory of the target JVM.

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
