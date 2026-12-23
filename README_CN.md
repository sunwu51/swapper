# JVM ByteSwap Tool
![logo](sw-ico.png)

![actions](https://github.com/sunwu51/JVMByteSwapTool/actions/workflows/main.yml/badge.svg)

这是一个能在jvm运行时热替换类的字节码的工具，特别适合`Spring Boot`框架，它基于`instrumentation` `ASM` `javassist` `JVMTI`等技术。

<p align="center">
  <img src="assets/architecture.svg" alt="swapper 架构图" width="100%" />
</p>

<p align="center">
  <a href="https://nanollm-assets.wuyao.org/jvmbyteswaptool/how-it-works.mp4">
    <img src="https://nanollm-assets.wuyao.org/jvmbyteswaptool/swap-loop.gif" alt="swapper 工作原理（90 秒视频）" width="100%" />
  </a>
  <br />
  <sub>▶ 点击观看 <b>swapper 工作原理</b>（90 秒视频）</sub>
</p>

## 浏览器在线体验

[打开在线体验](https://sunwu51.github.io/swapper/)。

直接在浏览器中运行 Alpine Linux、Spring Boot 和 Swapper。左侧可折叠的终端展示启动和 attach 过程，右侧自动打开真实的 Swapper Web UI，无需本地安装 JDK。建议使用新版 Chrome 或 Edge，首次启动可能需要几分钟。

# 用法
从 [release](https://github.com/sunwu51/JVMByteSwapTool/releases) 下载 `swapper.jar`，并确保运行环境是 `jdk8+`
```bash
$ java -jar swapper.jar

// 所有的 Java 进程会被列出
// 选择你要 attach 的 JVM 进程
// 然后后端服务会启动
```

如果你想更改 HTTP 端口或 WebSocket 端口，可以这样启动：
```bash
$ java -jar -Dw_http_port=9999 -Dw_ws_port=19999 swapper.jar
```

## Web UI
启动 `swapper.jar` 后，打开 `http://localhost:8000` 即可使用 Web UI。

![image](https://i.imgur.com/WSKkrxX.png)

现在你就可以体验`swapper`提供的各种功能了，例如`watch`某个方法，触发这个方法的时候，入参返回值和耗时将会被打印出来。

![image](https://i.imgur.com/RaEZ1w5.png)

这是众多功能之一的`watch`，想要查看更多信息可以查看[wiki](https://github.com/sunwu51/JVMByteSwapTool/wiki).

## TUI CLI
你也可以使用 TUI 客户端，交互逻辑与 Web UI 一致。

可以直接通过 npm 安装：
```bash
$ npm i -g jbs-client
$ jbs-client
```

或者从 [swapper-tui releases](https://github.com/sunwu51/swapper-tui/releases) 下载对应平台的 TUI 二进制可执行文件，然后运行：
```bash
$ jbs-client
```

![img](https://i.imgur.com/5HTimiI.png)

## MCP 工具
attach 之后，目标 JVM 会在 `http://localhost:8000/mcp` 提供 MCP 服务（JSON-RPC 2.0，`POST`）。Web UI 和 TUI 用的也是这个地址。

```bash
$ curl -X POST http://localhost:8000/mcp -H 'Content-Type: application/json' -d '{
  "jsonrpc": "2.0", "id": 1, "method": "tools/call",
  "params": {"name": "watch", "arguments": {"signature": "com.example.UserService#getUser", "logId": "w1"}}
}'
```

完整的参数定义可以通过 `tools/list` 获取。下表中**加粗**的参数必填。有两个可选参数很多工具都有：

- `logId`：给这次操作的日志打标记，之后用 `read_logs` 按它取日志。
- `classLoaderHash`：指定 ClassLoader，从 `list_classloaders` 获取。有多个同名类时需要传。

### 观察

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `watch` | 打印方法的入参、返回值、异常和耗时 | **`signature`**（`类名#方法名`）、`minCost`（毫秒）、`printFormat`（1 为 toString，默认；2 为 JSON）、`depthForJson`（默认 3）、`groovy`、`scriptOnly`、`maxHit`、`logId`、`classLoaderHash` |
| `outer_watch` | 打印外层方法内对某个方法的调用 | **`signature`**、**`innerSignature`**（`*#方法名` 匹配任意类）、`printFormat`、`depthForJson`、`includeNested`（默认 true）、`printLvt`（捕获局部变量）、`groovy`、`scriptOnly`、`maxHit`、`logId`、`classLoaderHash` |
| `trace` | 打印方法内每个调用的耗时 | **`signature`**、`minCost`、`ignoreZero`、`includeNested`（默认 true）、`maxHit`、`logId`、`classLoaderHash` |
| `monitor` | 在固定时间内统计方法的调用次数、异常、QPS 和耗时（min/avg/max、P50/P95/P99），到期打印一次汇总并自动卸载 | **`signature`**、`duration`（秒，默认 60，最大 3600）、`logId`、`classLoaderHash` |

命中结果是异步产生的，用 `read_logs` 读取。`watch`、`outer_watch`、`trace` 命中 `maxHit` 次后自动卸载，不传时默认 100 次，也可以在目标 JVM 上用 `-DmaxHit` 修改默认值。

### 修改

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `change_body` | 替换整个方法体 | **`className`**、**`method`**、**`paramTypes`**（无参传 `[]`）、**`body`**、`mode`、`logId`、`classLoaderHash` |
| `change_result` | 替换方法内某个调用的结果 | **`className`**、**`method`**、**`paramTypes`**、**`innerClassName`**（`*` 匹配任意类）、**`innerMethod`**、**`body`**、`mode`、`includeNested`（默认 true）、`logId`、`classLoaderHash` |
| `replace_class` | 替换已加载的类 | **`className`**、**`content`**（`.class` 文件的 base64）、`logId`、`classLoaderHash` |

`mode` 决定 `body` 用什么语言写：

| `mode` | 引擎 | `body` |
| --- | --- | --- |
| `2`（默认） | Groovy | Groovy 脚本，可用 `target`、`args`、`ctx`、`mdc`。`change_result` 中用 `proceed()` 调用原方法。 |
| `1` | ASM | Java 代码。`change_body` 中是方法体，用 `$1`、`$2` 取方法参数，`change_result` 中使用 `$1`、`$_`、`$proceed()`。 |
| `0` | Javassist | Java 代码，同样使用上述 `$` 变量。 |

`body` 是 Java 代码时必须传 `mode`。Groovy 脚本里没有捕获的异常会直接抛给业务。

### 执行

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `eval` | 执行 Groovy，以 `!` 开头则执行 shell 命令 | **`body`**、`logId`、`classLoaderHash` |
| `exec` | 编译并执行 Java 类 `w.Exec` | **`body`**（完整的类源码）、`logId`、`classLoaderHash` |
| `groovy_library` | 管理脚本间共用的 Groovy 函数 | **`action`**、`namespace`、`source`、`function`、`args`、`classLoaderHash` |

`groovy_library` 的 `action`：

| `action` | 作用 | 还需要的参数 |
| --- | --- | --- |
| `list` | 列出已注册的模块 | |
| `validate` | 只编译 | `namespace`、`source` |
| `run` | 执行其中一个函数，不注册模块 | `namespace`、`source`、`function`，可选 `args` |
| `publish` | 注册或替换模块 | `namespace`、`source` |
| `unload` | 删除模块，仍被生效中的脚本使用时会拒绝 | `namespace` |

发布后的函数可以按名字调用，例如 `demo.add(1, 2)`，在 `eval`、`watch`、`outer_watch` 以及 Groovy 引擎的 `change_body`、`change_result` 中都能用。模块保存在目标 JVM 的内存里。

### 查询

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `decompile` | 反编译已加载的类 | **`className`**、`logId`、`classLoaderHash` |
| `find_subclasses` | 查找已加载的子类和实现类 | **`className`**、`logId` |
| `list_classloaders` | 列出 ClassLoader | `className`（只列出加载了这个类的） |
| `read_logs` | 读取日志 | **`logId`**（`*` 表示全部）、`since`（毫秒时间戳）、`timeoutMs`（默认 0，最大 30000）、`maxLines`（默认 100，最大 500） |

### 管理

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `list_transformers` | 列出生效中的修改和 UUID | `logId` |
| `delete_transformer` | 删除一个并还原对应的类 | **`uuid`**、`logId` |
| `reset` | 删除全部并还原所有类 | `logId` |
