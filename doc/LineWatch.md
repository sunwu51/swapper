# LineWatch 源码行监控

在 Web 的 Watch → LineWatch 点击 Inspect lines，输入二进制类名。ClassLoader 使用页面顶部的选择。右侧面板左边是反编译代码，行号为“源码行 / 反编译行”，带绿条的行可以点选，右边列出每个源码行及其方法。选中后，属于同一个类、方法名、JVM 描述符和源码行的所有反编译行一起高亮，方法和源码行自动填入表单，描述符随所选条目一起提交。若一行对应多个来源，如链式调用或 lambda，列表只保留这些来源，从中选一个。点击 watch 安装，命中时输出执行该行之前的局部变量。

也可以在 Web、TUI 的 LineWatch、MCP 的 `line_watch` 或 Swapper Skill 的 `--line-watch` 中直接填写参数。以下示例观察 `pkg.Service` 的 save 方法。

```json
{
  "signature": "pkg.Service#save",
  "line": 42,
  "maxHit": 3,
  "printFormat": 2,
  "depthForJson": 3,
  "logId": "save-42"
}
```

MCP 和 Skill 还可以传可选的 `descriptor`，Web 和 TUI 表单不提供这一项。它是方法参数和返回值类型的 JVM 写法，如 `(I)V` 表示接收一个 int、无返回值，用来区分重载。行号通常已经能确定是哪个重载，可以省略。只有多个重载写在同一源码行时才需要，此时省略会观察包含该行的所有同名方法。

同名类有多个加载器时传 `classLoaderHash`。使用相同的 `logId` 调用 `read_logs` 获取输出。可用 `delete_transformer` 提前移除。OuterWatch 适合观察内层调用的入参、返回值和异常。LineWatch 适合观察行入口，包括没有方法调用的表达式和分支。

## Groovy 脚本

默认输出该行执行前的有效局部变量，包含 this 和方法参数。传了 `groovy` 则只输出脚本返回值，不再输出局部变量，需要的变量在脚本里自行返回。

```json
{
  "signature": "pkg.Service#save",
  "line": 42,
  "groovy": "if (locals.order.items.size() < 10) return skip(); return [id: locals.order.id, trace: mdc.traceId]",
  "logId": "save-42"
}
```

- 可用变量：`locals`（变量名到值的 Map，如 `locals.order`）、`target`（this，静态方法为 null）、`line`、`ctx`（Spring 上下文或 null）、`mdc`。此时方法尚未返回，`args`、`result`、`error`、`cost` 不提供，方法参数从 `locals` 取。
- 返回 `skip()` 不输出本次命中，但仍占用一次命中次数。脚本异常只写入日志（`groovy error:`），不影响业务。编译失败则不安装。
- 脚本在业务线程同步执行，拿到的是真实对象，应只读且避免阻塞。脚本结果按 `printFormat` 输出，字符串原样输出。脚本执行期间同一线程触发的 Watch 和 LineWatch 不记录。
- 已发布的函数库可按名字调用，如 `demo.add(1, 2)`。

## 行号和协议

- DecompileTransformer 收集重转换时收到的字节码。外层类和内部类共用一套 1 至 65535 的临时编号，每条指令占用一个。仅在反编译副本里移除原行号、栈映射帧和直接跳到下一条指令的无效 GOTO。ByteBuddy Advice 1.17.6 测试中，这种跳转会使 FernFlower 后续调用定位偏移。实际 TiaBridge 增强方式仍需目标字节码确认。
- FernFlower 与 ASM 使用相同副本。转换器始终把原字节数组交还 JVM。超出编号容量时整批回退原始行号映射，返回 `mappingWarning`，禁用分组点选，仍可手填。
- `decompile` 保留 `lineMapping` 的扁平整数对，每个真实行号仅保留一个代表行。`invocations[].originalLine` 为真实行号，缺失时为 -1。没有可靠文本位置的普通调用仍在 Inspect calls 列表中标记“未定位”，可用签名选择。构造器沿用原有过滤规则。OuterWatch 的签名按名称匹配重载。
- 新增的 `sourceLines[]` 包含 `declaringClass`、`method`、`descriptor`、`originalLine` 和已去重的 `decompiledLines[]`。反编译器会折叠、重排或丢弃一些指令，未映射的行不推测位置。只用真实行号安装，不记录重转换后可能变化的指令偏移。

## 运行语义和限制

- 对每个匹配的 LineNumberTable 入口，在标签及栈映射帧之后、首条指令之前插入探针。保留操作数栈上已有的值。循环、重复行号和编译器复制的 finally 路径可多次命中。多个 agent 共用首行时可能在注入代码前命中。Kotlin inline 生成的行号可能超出源文件范围，当前未解析 SMAP。
- 需要 `javac -g` 或等效调试信息。缺少行号表、局部变量表、指定方法或行号时安装失败。局部变量使用半开作用域和 ASM 帧类型共同筛选，跳过未初始化槽位。仅在方法入口按描述符补齐可能尚未进入调试作用域的 this 和参数。构造器初始化 this 前、无法分析的帧和超过 64 个有效变量的位置拒绝安装。
- 在构造快照前原子扣减次数。达到上限后旧帧跳过采集并异步卸载，默认使用 JVM 的 `-DmaxHit` 或 100。已获准的并发快照可能在卸载后完成。回调由 bootstrap 诊断桥隔离异常。
- 业务线程同步生成快照和日志，不挂起等待调试器。输出方式与 Watch 相同：格式 1 调用 `toString()`，格式 2 用 fastjson 输出带换行的 JSON，深度 1 至 5，默认 3，值为 null 的对象字段不显示，值为 null 的变量显示为 null。因此会在业务线程调用 getter 或 `toString()`，JPA 懒加载对象可能触发查询。`this` 只显示类名和哈希，避免展开注入的依赖，需要其字段时用脚本读取 `target`。输出没有长度上限。请避免在高频路径长期采集，并留意日志中的敏感数据。

## 回归入口

- `DecompileTransformerTest` 覆盖 Advice 增强、跨方法和内部类的重复行号、无行号与超限回退。
- `LineWatchTest` 使用真实 Instrumentation，覆盖方法重载、分支、循环、finally、lambda、非空栈、增强类、并发限次、删除、调试信息缺失和输出上限。
- Web 运行 `node --test src/tabs/forms/*.test.js`，TUI 运行 `bun test`。MCP schema 由 `McpDispatcherTest` 校验。
