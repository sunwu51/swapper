# Browser playground

Preview branch: `demo/browser-playground`. This branch alone publishes to
<https://sunwu51.github.io/swapper/> through `demo-pages.yml`; master and the
Swapper release workflow are unchanged. The first deployment may require allowing
this branch in the repository's `github-pages` environment deployment rules.

The left pane runs `unkernel-linux-react` with Alpine, a real ARM64 OpenJDK 17,
and a small Spring Boot application. Its startup script installs `gcompat` for
Swapper's glibc-linked ARM64 native library, downloads the latest released
`swapper.jar`, launches Spring on 8080, and attaches by PID. The right pane opens
port 8000 after HTTP readiness. The webshell can be folded without stopping Linux.
The example's `/hello` endpoint is available using **Call /hello**, or map port
8080 in **Ports & URLs**.

Try a Watch on class `demo.DemoApplication`, method `greet`, then call `/hello`.
Use Change Body with `return "Hot swapped, " + $1;` and call again to see the
change without restarting Spring. Each reload starts a fresh, ephemeral VM.

Requires a recent browser with WebAssembly JSPI (Chrome/Edge 137+ recommended),
HTTPS or localhost, enough memory for a 1 GiB guest, and a working Wisp proxy.
The proxy URL is configurable before startup. Guest downloads use Wisp; the kernel,
Alpine root image, and precompiled Spring JAR are served by Pages. No backend JVM
or uploaded user data is needed. Keep the host tab open: mapped URLs work only in
the browser running that VM. First startup may take several minutes.

## Local development

From the repository root (JDK 17 and Node 22+):

```sh
./mvnw -f demo/spring/pom.xml package
cp demo/spring/target/demo.jar demo/public/demo.jar
cd demo
npm ci
npm run prepare-assets
npm run dev
```

Open <http://127.0.0.1:5173/swapper/>. `npm run build` builds static assets. Override
`DEMO_BASE_PATH` for a different deployment path; the service worker and distro
URLs follow this path. Do not use a static host that strips HTTP Range support
from the Alpine EROFS image.

Setup failures remain visible in the terminal. After fixing the cause, retry with
`sh /mnt/demo/bootstrap.sh`. Spring output is saved in
`/opt/swapper-demo/spring.log`. The JDK and Spring heaps are limited to fit the
guest; CPU emulation performance and compatibility must be tested in a real
browser, rather than inferred from a successful Vite build.

This adds a documentation playground only. It does not change Swapper's Web UI,
TUI, MCP protocol, or skill tool schema.
