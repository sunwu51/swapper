# Browser playground

Preview branch: `demo/browser-playground`. This branch alone publishes to
<https://sunwu51.github.io/swapper/> through `demo-pages.yml`; master and the
Swapper release workflow are unchanged. The first deployment may require allowing
this branch in the repository's `github-pages` environment deployment rules.

The top pane runs `unkernel-linux-react` with Alpine, a real ARM64 headless OpenJDK 17 (including attach and compiler modules),
and a small Spring Boot application. CI prefetches signed Alpine APKs; the page shows downloaded bytes and file count before booting Alpine, then mounts the files for offline installation. A stalled download can be canceled and retried.
Its startup script installs `gcompat` for
Swapper's glibc-linked ARM64 native library, uses a cached `swapper.jar` only after checking GitHub that it is still the latest
release (otherwise it downloads the latest release inside the guest), launches Spring on 8080, and attaches by PID. The lower pane opens
port 8000 after HTTP readiness. The webshell can be folded without stopping Linux. The preview serves the embedded Swapper editor with Monaco’s light theme.
The example's `/hello` endpoint is available using **Call /hello**, or map port
8080 in **Ports & URLs**.

Try a Watch on class `demo.DemoApplication`, method `greet`, then call `/hello`.
Use Change Body with parameter type `java.lang.String`, select the Javassist
engine, and enter `{ return "Hot swapped, " + $1; }`. Wait for the success log,
then call again to see the
change without restarting Spring. Each reload starts a fresh, ephemeral VM.

Requires a recent browser with WebAssembly JSPI (Chrome/Edge 137+ recommended),
HTTPS or localhost, enough memory for a 1 GiB guest, and a working Wisp proxy.
The proxy URL is configurable before startup. The kernel, signed APKs, Alpine root image, precompiled Spring JAR, and cached
Swapper release are served by Pages. Guest-side fallback downloads use Wisp. No backend JVM
or uploaded user data is needed. Keep the host tab open: mapped URLs work only in
the browser running that VM. First startup may take several minutes.

## Local development

From the repository root (JDK 17, Node 22+, and a running Docker engine):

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
URLs follow this path. The browser downloads the small Alpine image as a Blob
and serves range reads locally.

Setup failures remain visible in the terminal. After fixing the cause, retry with
`sh /mnt/demo/bootstrap.sh`. Spring output is saved in
`/opt/swapper-demo/spring.log`. The JDK and Spring heaps are limited to fit the
guest; CPU emulation performance and compatibility must be tested in a real
browser, rather than inferred from a successful Vite build.

This adds a documentation playground only. It does not change Swapper's Web UI,
TUI, MCP protocol, or skill tool schema.

## Component compatibility patch

`npm ci` applies `scripts/patch-unkernel.mjs` to the pinned
`unkernel-linux-react@0.1.0`: completed prompt waits must cancel their timeout.
Otherwise an old timer drops a later long-running initialization waiter and the
terminal stays locked after successful attach. The patch is idempotent and fails
if the expected upstream code changes. Remove it after upgrading to an upstream
version containing this fix.
