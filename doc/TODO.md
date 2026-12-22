# Swapper 开发计划

第 1 项已接入 Watch、OuterWatch、ChangeBody 和 ChangeResult。第 2 项函数库已实现注册、校验、试运行、热更新和可选字段；真实 OTEL / Spring 应用验收仍待完成。第 3、4 项尚未开始。示例中的脚本 API 和输出格式用于说明预期行为，具体名称在实现时确定。

| 顺序 | 功能 | 首版验收目标 |
| --- | --- | --- |
| 1 | 运行时 Groovy | 两个线程同时命中同一 Watch，各自得到正确的业务类和调用数据 |
| 2 | Groovy 函数库 | 保存一次 OTEL 辅助函数后，可在多个脚本中复用，也可直接勾选输出 |
| 3 | Branch Trace | 看出实际执行了哪些比较，以及哪个条件使后续逻辑跳过 |
| 4 | Monitor | 连续观测一分钟，只输出统计摘要，到期自动停止 |

第 2 项依赖第 1 项的类加载和执行隔离。第 3、4 项可以独立实现。

## 1. 运行时 Groovy

先在 Watch 和 OuterWatch 的退出回调中支持 Groovy。保留默认输出和主动执行 Groovy 的交互变量。

**不兼容变更**：Watch 和 OuterWatch 已移除 `ognl`、`variables`。旧请求会返回迁移提示。请改用 `groovy`，用 `target`、`args`、`result`、`error` 分别替换 `#root`、`#req`、`#res`、`#exp`，自定义变量改用 `def` 声明。

### 第一阶段：先验证执行模型

- [x] 复用 [GroovyBundle](../src/main/java/w/core/GroovyBundle.java) 的类加载逻辑，独立实现脚本编译和运行。现有交互式 `eval` 按引擎加锁并复用上下文，不能直接放到业务请求路径上。
- [x] 按实际插桩类的 ClassLoader 身份、任务和脚本版本隔离编译产物。覆盖静态方法、同名类由不同加载器加载、业务线程上下文类加载器（TCCL）与目标加载器不同的情况。
- [x] 安装时预编译，命中时在原业务线程创建独立的 Script 和 Binding。默认保留业务 TCCL，确需切换时在 `finally` 中恢复。明确脚本静态字段和业务对象仍可能共享。
- [x] 用并发屏障让同一接入点的两次调用同时进入脚本，验证参数、局部变量、返回值和异常互不串扰。再验证同一位置安装两个不同脚本时互不覆盖。
- [x] 验证编译失败、运行异常、脚本再次调用被观察方法、执行中卸载等场景。卸载后释放任务持有的脚本、绑定和加载器引用。

### 第二阶段：接入 Watch / OuterWatch

从 [AgentDiagnosticListener](../src/main/java/w/core/diagnostic/AgentDiagnosticListener.java) 的两个退出回调接入。首版只处理观察结果，不通过脚本返回值替换业务返回值。

```groovy
if (args[0]?.userId != 10086) return skip()
return [orderId: args[0].id, costMs: cost, error: error?.message]
```

- [x] 提供 `target`、`args`、`result`、`error`、`cost`（毫秒）。OuterWatch 的 `target` 沿用外层方法的 this，参数、结果和异常对应内层调用，额外提供调用行号 `line`。两者均提供 `ctx` 和 `mdc`，仅 OuterWatch 开启 LVT 时提供 `locals`。
- [x] 支持仅输出脚本结果、追加到原日志和 `skip()` 跳过本次输出。区分返回 `null` 和跳过，跳过输出仍消耗一次任务次数。
- [x] 仅输出脚本结果时避免默认参数快照及结果序列化。验证脚本抛错不会替换原返回值或原异常。提示脚本仍可能阻塞业务线程或修改传入对象。

请求字段为 `groovy` 和 `scriptOnly`。默认追加脚本结果，`scriptOnly: true` 仅输出脚本结果。脚本在业务线程同步运行，避免阻塞或修改业务对象。详细示例见 [Swapper Skill](../skills/swapper/SKILL.md#use-groovy-with-watch)。

### 第三阶段：ChangeBody / ChangeResult

- [x] 保留 Java 模式，分别定义 Groovy 方法体替换和调用结果替换的语义。覆盖原调用是否执行、基本类型拆箱、void、异常传播及撤销，避免重复执行业务调用。

使用 `mode: 2` 时，`body` 为 Groovy 脚本。ChangeBody 直接替换方法体。ChangeResult 可以直接返回以跳过内层调用，也可以修改 `args` 后按需多次调用 `proceed()`。每次均使用当前参数，需自行评估副作用；未捕获的异常直接传给调用方，不自动重试。详见 [Groovy 替换示例](../skills/swapper/SKILL.md#use-groovy-for-replacements)。

## 2. Groovy 函数库与可选附加字段

把项目常用的辅助函数保存成 Groovy 文件。主动执行、Watch 和 OuterWatch 共享函数定义，各次执行使用自己的调用上下文。

- [x] 支持编辑、编译、加载、重载和卸载。按目标加载器解析业务依赖。新版本编译失败时保留旧版，切换时允许正在执行的调用使用旧版完成。
- [ ] 在真实 OTEL 应用验收 `otel.traceId()` 和 `otel.current()`。已提供示例，隔离 ClassLoader 和线程上下文测试通过（模拟 OTEL API），尚未接入真实业务应用。
- [x] 普通函数供脚本调用。显式标记为可选字段的无参函数才出现在勾选列表中。元数据包含稳定标识、显示名、分组和依赖类。首版不要求打包 Java SPI JAR。

首版通过 Web UI Library、TUI GroovyLibrary 和 MCP `groovy_library` 管理。模块在目标 JVM 内存注册，源码及元数据可导入导出；示例位于 `examples/groovy-libraries`。命名空间可在 Eval、Watch、OuterWatch、Groovy ChangeBody/ChangeResult 中调用。Watch 可通过 `libraryFields` 选择输出字段。

### 如何判断 HTTP Request 是否存在

| 时机 | 判断依据 | 界面或输出 |
| --- | --- | --- |
| 注册时 | 函数声明提供 HTTP Request 字段 | 列出可选项 |
| 选择目标应用时 | 目标加载器能否解析所需 Spring Web 类 | 缺依赖时禁用并显示原因 |
| 每次命中时 | 当前线程的 RequestAttributes 是否为 ServletRequestAttributes | 有请求时输出方法和 URI，无请求时省略字段 |

- [x] 用模拟 HTTP 请求上下文与无请求线程验证隔离；未勾选函数不执行；空值省略，单个字段失败不影响其他输出。
- [ ] 在真实 Spring Web 应用中用同一个方法分别由 HTTP 请求和定时任务触发，进行验收。

## 3. Branch Trace 条件分支追踪

在现有 [TraceTransformer](../src/main/java/w/core/model/TraceTransformer.java) 中增加可选的条件追踪，保留方法调用和耗时视图。定位仍以方法为入口，行号仅辅助阅读。

- [ ] 首版覆盖整数、引用相等和空值判断。记录分支位置、实际操作数、跳转方向，复用操作数栈已有的值，禁止重新执行 getter 或判断表达式。
- [ ] 同一行有多个条件时，用方法内的指令位置区分。没有行号表时仍能定位分支。限制循环中的事件数并标明截断。
- [ ] 先展示可验证的字节码比较结果，再考虑 switch 和源码条件映射。编译器可能反转跳转方向，无法确定时保留字节码语义。

例如源码为 `isVip() && amount > 100 && enabled()`，当金额为 89 时，可能观察到以下记录。

```text
L16 #1  IFEQ       1          未跳转
L16 #2  IF_ICMPLE  89, 100    跳转
```

- [ ] 用带计数器的条件方法验证短路行为。上述场景中 `isVip()` 只调用一次，`enabled()` 从未执行，也不会被记为返回 false。关闭分支追踪后原 Trace 输出保持不变。

## 4. Monitor 限时性能统计

对指定方法的真实流量做限时统计，不主动发请求，不逐次打印日志。首版默认观测 60 秒，到期输出一次汇总。

- [ ] 复用方法进入和退出回调，用单调时钟记录耗时。只收集计数和延迟，不保存参数、返回值或异常对象。
- [ ] 输出实际观测时长、总次数、成功数、异常数、异常率、QPS、最小值、平均值、最大值、P50/P95/P99。使用线程安全计数和有界延迟直方图，注明百分位精度。
- [ ] 约定统计窗口。首版建议只统计窗口内进入且在截止前退出的调用，单列截止时未完成数。QPS 按完成次数除以实际观测秒数计算。
- [ ] 验证零流量、并发、异常、跨窗口长调用、手动停止和自动到期。汇总只生成一次，结束后卸载本任务且不影响同位置的其他任务。

后续按需增加周期刷新、OuterWatch 调用位置统计和有分组数量上限的 Groovy 分组。

## 每项交付前

- [ ] 检查 Web UI、TUI、MCP 工具参数及描述、[Swapper Skill](../skills/swapper/SKILL.md) 是否需要同步更新。
- [ ] 更新受影响的入口和协议测试，验证旧请求的默认行为，完成构建与测试后再提交。
