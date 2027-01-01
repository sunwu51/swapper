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

## 终端界面（TUI）

从 0.0.27 开始，`swapper.jar` 内置 Ink 客户端。请在**运行终端的机器**上安装 **Node.js 22 或更高版本**，无需全局安装 npm 包或单独下载 TUI。仅使用 Agent 或 Web UI 时无需 Node.js。

要在 attach 后直接打开终端界面，请将 `12345` 换成目标 JVM 的 PID。

```sh
java -jar swapper.jar 12345 --tui
```

如果已经 attach，直接连接现有服务即可。以下命令二选一，默认地址为 `http://127.0.0.1:8000`。

```sh
java -jar swapper.jar --tui
java -jar swapper.jar --tui http://127.0.0.1:9999
```

启动器会调用 `node` 运行内置脚本，退出时清理临时文件。也可以从与 Agent 配套的 JAR 中提取脚本，用 Node.js 直接启动。升级 Swapper 后请重新提取。

```sh
jar xf swapper.jar tui/swapper.mjs
node tui/swapper.mjs http://127.0.0.1:8000
```

请使用至少 80 列、23 行的交互式终端。点击工具名或按 Ctrl+P / Ctrl+N 切换工具，Tab 切换输入项。点击执行按钮或按 Ctrl+S 后，按 Y 确认。可以在日志区使用滚轮，也可以按 Ctrl+G 后用方向键滚动。Ctrl+C 退出客户端，已安装的 Watch 会继续生效，直到被移除或达到命中上限。

![Swapper 终端中的 Watch 脚本和 Spring Boot 方法调用日志](assets/tui.png)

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
| `watch` | 打印方法的入参、返回值、异常和耗时 | **`signature`**（`类名#方法名`）、`minCost`（毫秒）、`printFormat`（1 为 toString，默认；2 为 JSON）、`depthForJson`（默认 3）、`engine`、`script`、`groovy`、`scriptOnly`、`maxHit`、`logId`、`classLoaderHash` |
| `outer_watch` | 打印外层方法内对某个方法的调用 | **`signature`**、**`innerSignature`**（`*#方法名` 匹配任意类）、`printFormat`、`depthForJson`、`includeNested`（默认 true）、`printLvt`（捕获局部变量）、`engine`、`script`、`groovy`、`scriptOnly`、`maxHit`、`logId`、`classLoaderHash` |
| `line_watch` | 在指定源码行执行前读取局部变量 | **`signature`**、**`line`**、`descriptor`、`engine`、`script`、`groovy`、`printFormat`、`depthForJson`、`maxHit`、`logId`、`classLoaderHash` |
| `trace` | 打印方法内每个调用的耗时 | **`signature`**、`minCost`、`ignoreZero`、`includeNested`（默认 true）、`maxHit`、`logId`、`classLoaderHash` |
| `monitor` | 在固定时间内统计方法的调用次数、异常、QPS 和耗时（min/avg/max、P50/P95/P99），到期打印一次汇总并自动卸载 | **`signature`**、`duration`（秒，默认 60，最大 3600）、`logId`、`classLoaderHash` |
| `mbean` | 只读浏览 JMX MBean：内存、线程、GC、连接池等已经暴露的指标 | `action`（`list` 默认，或 `read`）、`query`（`list` 用，ObjectName 模式或普通文本）、`objectName`（`read` 必填，可用通配符）、`attributes`、`server`、`limit` |

`mbean` 直接返回结果。其他工具的命中结果是异步产生的，用 `read_logs` 读取。`watch`、`outer_watch`、`trace` 命中 `maxHit` 次后自动卸载，不传时默认 100 次，也可以在目标 JVM 上用 `-DmaxHit` 修改默认值。

### 修改

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `change_body` | 替换整个方法体 | **`className`**、**`method`**、**`paramTypes`**（无参传 `[]`）、**`body`**、`engine`、`logId`、`classLoaderHash` |
| `change_result` | 替换方法内某个调用的结果 | **`className`**、**`method`**、**`paramTypes`**、**`innerClassName`**（`*` 匹配任意类）、**`innerMethod`**、**`body`**、`engine`、`includeNested`（默认 true）、`logId`、`classLoaderHash` |
| `replace_class` | 替换已加载的类 | **`className`**、**`content`**（`.class` 文件的 base64）、`logId`、`classLoaderHash` |
| `mbean_write` | 修改 MBean 属性或触发操作，`reset` 无法还原 | **`action`**（`set` 或 `invoke`）、**`objectName`**、`attribute` 和 `value`（`set` 用）、`operation`、`args` 和 `signature`（`invoke` 用）、`server`、`logId` |

`engine` 决定 `body` 用什么语言写：

| `engine` | 引擎 | `body` |
| --- | --- | --- |
| `groovy`（默认） | Groovy | Groovy 脚本，可用 `target`、`args`、`ctx`、`mdc`。`change_result` 中用 `proceed()` 调用原方法。 |
| `asm` | ASM | Java 代码。`change_body` 中是方法体，用 `$1`、`$2` 取方法参数，`change_result` 中使用 `$1`、`$_`、`$proceed()`。 |
| `javassist` | Javassist | Java 代码，同样使用上述 `$` 变量。 |

`body` 是 Java 代码时必须传 `engine`。Groovy 脚本里没有捕获的异常会直接抛给业务。

两种替换都兼容旧数字 `mode`（0 Javassist、1 ASM、2 Groovy）。同时传入两个字段时必须一致。`exec` 默认使用 `engine: "janino"`，旧的预留字段 `mode` 仍会被忽略。

### 执行

| 工具 | 作用 | 参数 |
| --- | --- | --- |
| `eval` | 按 ClassLoader 保留 Groovy 交互上下文，Groovy 支持用 `!` 执行 shell 命令 | **`body`**、`engine`、`logId`、`classLoaderHash` |
| `exec` | 运行 Java 类 `w.Exec`（Janino）或 Kotlin 文件 | **`body`**（完整源码）、`engine`、`logId`、`classLoaderHash` |
| `groovy_library` | 管理脚本间共用的 Groovy 函数 | **`action`**、`namespace`、`source`、`function`、`args`、`classLoaderHash` |

`groovy_library` 的 `action`：

| `action` | 作用 | 还需要的参数 |
| --- | --- | --- |
| `list` | 列出已注册的模块 | |
| `validate` | 只编译 | `namespace`、`source` |
| `run` | 执行其中一个函数，不注册模块 | `namespace`、`source`、`function`，可选 `args` |
| `publish` | 注册或替换模块 | `namespace`、`source` |
| `unload` | 删除模块，仍被生效中的脚本使用时会拒绝 | `namespace` |

发布后的函数可以按名字调用，例如 `demo.add(1, 2)`，在 `eval`、`watch`、`outer_watch`、`line_watch`、`change_body`、`change_result` 的 Groovy 脚本中都能用。模块保存在目标 JVM 的内存里。

### 可选 Kotlin 引擎

每个新版 Release 提供 `swapper.jar` 和可选的 `swapper-kotlin.jar`。普通使用只需主包。选择 Kotlin 时只查询本地状态，点击 **Download Kotlin support** 后才由目标 JVM 从同一 GitHub Release 下载约 63 MiB 的支持包。页面显示已下载字节、百分比、SHA-256 校验和安装状态。下载失败可重试。

没有 Web UI 时，通过 MCP 工具 `kotlin_plugin` 传入 `{"action":"status"}`，获取目标 JVM 实际使用的 `command`（含 wget）、`archive` 路径和校验值。请以目标 JVM 的运行账号在目标机器上执行该命令。内网机器也可以把**同一 Release** 的支持包复制到该路径，无需自行解压，下一次使用 Kotlin 时会在本地校验并安装。经用户明确要求，也可用 `{"action":"install"}` 让目标 JVM 下载，再轮询 `status`。TUI 提供 KotlinPlugin 菜单。

默认目录为 `~/.swapper/plugins/kotlin/2.4.21/v<Swapper版本>/`，根目录可通过 `-Dswapper.kotlin.dir=/path/to/jars` 修改。仍支持已有的解压目录。未附带配套校验值的源码构建使用 `./mvnw -f plugins/kotlin/pom.xml package` 安装。运行 `./mvnw -Dswapper.test.kotlin=true test` 可验证 Kotlin 集成。

在 Web UI 或 TUI 中选择 Kotlin，或通过 MCP 分别给 `exec` 和 `watch` 传入以下参数。

```json
{"engine":"kotlin","body":"fun exec() = listOf(1, 2, 3).sum()"}
```

```json
{"signature":"pkg.Service#run","engine":"kotlin","script":"if (cost < 100L) skip() else result","scriptOnly":true}
```

每次 Kotlin Exec 和安装 Watch 时都会在目标主机启动独立编译进程，超时 45 秒，堆上限 512 MiB。目标 JVM 加载标准库和编译产物，Watch 命中时在业务线程同步调用编译好的函数。Kotlin Exec 接收完整文件，入口为公开、无参的顶层函数 `fun exec()`。每次独立执行，不注入变量，非空且非 Unit 的结果以文本返回。Watch 脚本每次命中都使用独立变量。可在开头逐行写 `import`，最后一个表达式或 `return` 提供返回值。Kotlin 中的 `!` 表示逻辑取反。Groovy 仍可用旧字段 `groovy`，它与 `script` 互斥。

目标加载器能加载 Spring 的 `ApplicationContext` 时，Kotlin Watch 的 `ctx` 类型为 `ApplicationContext?`，可直接写 `ctx?.getBean("myBean")`。否则保留 `Any?`。其他变量包括`mdc`（`Map<String, String>`）和选中的 `classLoader`。Watch 和 OuterWatch 还可用 `target`、`args`、`result`、`error` 和毫秒数 `cost`。OuterWatch 另有 `line`，开启 `printLvt` 后可用 `locals`。LineWatch 提供 `target`、`line` 和 `locals`，只打印脚本结果。可用 `locals["order"] as? Order` 转换类型，Groovy 和 Kotlin 脚本返回 `skip()` 时跳过本次输出，不占用默认或自定义的 `maxHit` 次数。

编译器默认使用目标 JVM 的 Java，可用 `-Dswapper.kotlin.java=/path/to/java` 指定另一个 JDK。Agent 将目标加载器及其父加载器的目录、普通 JAR、Spring Boot 嵌套路径和 Swapper API 组成有序的编译路径。外层以 STORED 保存的嵌套 JAR 可直接读取，无需解包。脚本优先复用目标加载器可见的 Kotlin 标准库，缺失时使用插件标准库。旧插件需重新安装以生成 `plugins/swapper-classpath.jar`。自定义加载器未公开的路径可通过 `-Dswapper.kotlin.classpath=...` 补充，使用系统路径分隔符。运行时目标加载器也必须能解析这些业务类。

### Kotlin 源码库

在 **Library → Kotlin** 保存完整 Kotlin 文件，在 Kotlin Exec、Watch、OuterWatch 或 LineWatch 中勾选要用的库和依赖。源码保存在当前浏览器的同源存储中，只随请求发送选中的文件。文件名用于错误定位，调用名由源码里的 `object`、函数和包名决定。库函数需要的 `ctx`、`args` 等变量由调用方显式传入。同一 Watch 的多个线程可能共用一个 `object`，避免把租户等请求状态存进单例字段。

MCP 通过 `libraries` 传入文件名到源码的映射。TUI 的 Kotlin libraries JSON 字段只需填写这个映射。文件名限 1 到 100 个英文字母、数字或下划线，不能以数字开头。下面的 Exec 请求返回 43。

```json
{"engine":"kotlin","libraries":{"tenant":"object tenant { fun <T> run(id: Long, block: (Long) -> T): T = block(id) }"},"body":"fun exec() = tenant.run(42L) { it + 1 }"}
```

Watch 使用 `script`，例如 `tenant.run(42L) { result }`。每次安装时库和脚本一次编译，已有 Watch 不受库修改或删除影响，重新安装后才会更新。只使用可信源码。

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
