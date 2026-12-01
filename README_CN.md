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

[打开在线体验](https://sunwu51.github.io/swapper/) · 当前为 `demo/browser-playground` 分支预览。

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
