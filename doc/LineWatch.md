# LineWatch 源码行监控

在 Web 的 Watch → LineWatch 输入二进制类名，必要时选择或填写 ClassLoader，点击 Inspect lines。左侧数字为源码行和反编译行。选择一行时，属于同一个类、方法名、JVM 描述符和源码行的所有反编译行一起高亮。若一行对应多个来源，如链式调用或 lambda，须先选定其中一个目标。确认后安装，命中时输出执行该行之前的局部变量。

也可以在 Web、TUI 的 LineWatch、MCP 的 `line_watch` 或 Swapper Skill 的 `--line-watch` 中直接填写参数。以下示例观察 `pkg.Service` 中接收一个 int 的 save 方法。

```json
{
  "signature": "pkg.Service#save",
  "descriptor": "(I)V",
  "line": 42,
  "maxHit": 3,
  "printFormat": 2,
  "depthForJson": 3,
  "logId": "save-42"
}
```

同名类有多个加载器时传 `classLoaderHash`。使用相同的 `logId` 调用 `read_logs` 获取输出。可用 `delete_transformer` 提前移除。OuterWatch 适合观察内层调用的入参、返回值和异常。LineWatch 适合观察行入口，包括没有方法调用的表达式和分支。

## 行号和协议

- DecompileTransformer 收集重转换时收到的字节码。外层类和内部类共用一套 1 至 65535 的临时编号，每条指令占用一个。仅在反编译副本里移除原行号、栈映射帧和直接跳到下一条指令的无效 GOTO。ByteBuddy Advice 1.17.6 测试中，这种跳转会使 FernFlower 后续调用定位偏移。实际 TiaBridge 增强方式仍需目标字节码确认。
- FernFlower 与 ASM 使用相同副本。转换器始终把原字节数组交还 JVM。超出编号容量时整批回退原始行号映射，返回 `mappingWarning`，禁用分组点选，仍可手填。
- `decompile` 保留 `lineMapping` 的扁平整数对，每个真实行号仅保留一个代表行。`invocations[].originalLine` 为真实行号，缺失时为 -1。没有可靠文本位置的普通调用仍在 Inspect calls 列表中标记“未定位”，可用签名选择。构造器沿用原有过滤规则。OuterWatch 的签名按名称匹配重载。
- 新增的 `sourceLines[]` 包含 `declaringClass`、`method`、`descriptor`、`originalLine` 和已去重的 `decompiledLines[]`。反编译器会折叠、重排或丢弃一些指令，未映射的行不推测位置。只用真实行号安装，不记录重转换后可能变化的指令偏移。

## 运行语义和限制

- 对每个匹配的 LineNumberTable 入口，在标签及栈映射帧之后、首条指令之前插入探针。保留操作数栈上已有的值。循环、重复行号和编译器复制的 finally 路径可多次命中。多个 agent 共用首行时可能在注入代码前命中。Kotlin inline 生成的行号可能超出源文件范围，当前未解析 SMAP。
- 需要 `javac -g` 或等效调试信息。缺少行号表、局部变量表、指定方法或行号时安装失败。局部变量使用半开作用域和 ASM 帧类型共同筛选，跳过未初始化槽位。仅在方法入口按描述符补齐可能尚未进入调试作用域的 this 和参数。构造器初始化 this 前、无法分析的帧和超过 64 个有效变量的位置拒绝安装。
- 在构造快照前原子扣减次数。达到上限后旧帧跳过采集并异步卸载，默认使用 JVM 的 `-DmaxHit` 或 100。已获准的并发快照可能在卸载后完成。回调由 bootstrap 诊断桥隔离异常。
- 业务线程同步生成快照和日志，不挂起等待调试器。文本格式 1 对复杂对象只展示类型和身份标识。JSON 格式 2 读取可访问的声明字段和数组，深度 1 至 5，默认 3，每层最多展示 12 项，总预算 128 个值，字符串预览 256 个字符，单条日志最多 8192 个字符。避免调用业务 getter、迭代器及自定义 toString。请避免在高频路径长期采集，并留意日志中的敏感数据。

## 回归入口

- `DecompileTransformerTest` 覆盖 Advice 增强、跨方法和内部类的重复行号、无行号与超限回退。
- `LineWatchTest` 使用真实 Instrumentation，覆盖方法重载、分支、循环、finally、lambda、非空栈、增强类、并发限次、删除、调试信息缺失和输出上限。
- Web 运行 `node --test src/tabs/forms/*.test.js`，TUI 运行 `bun test`。MCP schema 由 `McpDispatcherTest` 校验。
