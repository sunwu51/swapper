import React, { useCallback, useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import { UnkernelLinux } from "unkernel-linux-react";
import bootstrap from "./bootstrap.sh?raw";
import "./style.css";

const base = import.meta.env.BASE_URL;
const initCommands = [
  "while [ ! -f /mnt/demo/bootstrap.sh ]; do sleep 1; done",
  "sh /mnt/demo/bootstrap.sh",
];

function App() {
  const vm = useRef(null);
  const boot = useRef(0);
  const [distroUrl, setDistroUrl] = useState(null);
  const [loadingImage, setLoadingImage] = useState(false);
  const started = Boolean(distroUrl);
  useEffect(() => () => { if (distroUrl) URL.revokeObjectURL(distroUrl); }, [distroUrl]);
  const [collapsed, setCollapsed] = useState(false);
  const [status, setStatus] = useState("idle");
  const [error, setError] = useState("");
  const [ready, setReady] = useState(false);
  const [frame, setFrame] = useState(0);
  const [response, setResponse] = useState("");
  const [calling, setCalling] = useState(false);
  const [wisp, setWisp] = useState("wss://wisp.mercurywork.shop/");
  const [instance] = useState(
    () => `swapper-${crypto.randomUUID().slice(0, 8)}`,
  );
  const mappedUrl = (port, path = "/") => vm.current?.vmUrl(port, path);

  const onStatus = useCallback(async (next) => {
    setStatus(next);
    if (next !== "running") {
      setReady(false);
      return;
    }
    const controller = vm.current.controller;
    if (boot.current === controller.bootId) return;
    boot.current = controller.bootId;
    setError("");
    try {
      const get = async (path) => {
        const revision = import.meta.env.VITE_DEMO_REVISION || 'local';
        const response = await fetch(`${base}${path}?v=${encodeURIComponent(revision)}`, { cache: 'no-store' });
        if (!response.ok)
          throw new Error(`Asset ${path}: HTTP ${response.status}`);
        return response;
      };
      const [jar, runtime] = await Promise.all([
        get("demo.jar").then((r) => r.arrayBuffer()),
        get("runtime.json").then((r) => r.json()),
      ]);
      const packages = {};
      await Promise.all(
        runtime.apkFiles.map(async (name) => {
          packages[name] = new Uint8Array(
            await (await get(`apk/${name}`)).arrayBuffer(),
          );
        }),
      );
      const files = {
        "demo.jar": new Uint8Array(jar),
        "bootstrap.sh": bootstrap,
        apk: packages,
      };
      // Use the build's cached release only after checking that it is still latest.
      // API/CORS/rate-limit failures fall back to a live guest-side download.
      try {
        const latest = await fetch(
          "https://api.github.com/repos/sunwu51/swapper/releases/latest",
          {
            cache: "no-store",
            signal: AbortSignal.timeout(10000),
          },
        );
        if (
          latest.ok &&
          (await latest.json()).tag_name === runtime.swapperTag
        ) {
          files["swapper.jar"] = new Uint8Array(
            await (await get("swapper.jar")).arrayBuffer(),
          );
        }
      } catch {
        /* bootstrap.sh downloads the latest release itself. */
      }
      await controller.kernel.mount("/mnt/demo", files, {
        readOnly: true,
        timeout: 120000,
      });
    } catch (e) {
      setError(e.message);
    }
  }, []);

  useEffect(() => {
    if (status !== "running") return;
    let cancelled = false;
    let timer;
    async function check() {
      try {
        const controller = vm.current.controller;
        const failure = await controller.exec("/bin/cat", [
          "/tmp/swapper-setup-error",
        ]);
        if (failure.exitCode === 0) {
          if (!cancelled)
            setError(
              "Setup failed. Check the webshell, then retry: sh /mnt/demo/bootstrap.sh",
            );
        }
        const ports = await controller.scanPorts();
        if (
          ports.some((p) => p.port === 8000) &&
          controller.getState().swReady
        ) {
          const res = await fetch(mappedUrl(8000), {
            signal: AbortSignal.timeout(15000),
          });
          if (res.ok) {
            if (!cancelled) setReady(true);
            return;
          }
        }
      } catch {
        /* The JVM may still be starting. */
      }
      if (!cancelled) timer = setTimeout(check, 4000);
    }
    check();
    return () => {
      cancelled = true;
      clearTimeout(timer);
    };
  }, [status]);

  async function callExample() {
    setCalling(true);
    try {
      const res = await fetch(mappedUrl(8080, "/hello?name=Swapper"), {
        signal: AbortSignal.timeout(30000),
      });
      if (!res.ok) throw new Error(`Example returned HTTP ${res.status}`);
      setResponse(await res.text());
    } catch (e) {
      setResponse(e.message);
    } finally {
      setCalling(false);
    }
  }

  return (
    <div className="app">
      <header className="topbar">
        <a
          className="brand"
          href="https://github.com/sunwu51/swapper"
          target="_blank"
          rel="noreferrer"
        >
          <span className="mark">⇄</span> swapper{" "}
          <span className="tag">PLAYGROUND</span>
        </a>
        <div className="top-right">
          <span className={`status ${ready ? "live" : ""}`} role="status">
            {ready
              ? "Attached · ready"
              : status === "running"
                ? "Preparing Java & attaching…"
                : status === "idle"
                  ? "Ready to boot"
                  : status}
          </span>
          <a
            href="https://github.com/sunwu51/swapper/tree/demo/browser-playground"
            target="_blank"
            rel="noreferrer"
          >
            Source ↗
          </a>
        </div>
      </header>
      <section className="intro">
        <div>
          <span className="eyebrow">A REAL JVM. IN YOUR BROWSER.</span>
          <h1>
            Change running code.
            <br className="mobile-break" /> See it happen.
          </h1>
          <p>
            Alpine Linux → OpenJDK → Spring Boot → Swapper attach. No local
            installation.
          </p>
        </div>
        <div className="runtime">
          Alpine / ARM64
          <br />
          <span>1 GiB RAM · runs locally in this tab</span>
        </div>
      </section>
      <section className="guide" aria-label="Try it">
        <span className="step">
          <b>01</b> Start the playground
        </span>
        <span className="step">
          <b>02</b> Watch <code>demo.DemoApplication#greet</code>
        </span>
        <span className="step">
          <b>03</b> Call the example, then change its return value
        </span>
      </section>
      {error && (
        <div className="error" role="alert">
          {error} · See the webshell for details.
        </div>
      )}
      <main className={`workspace ${collapsed ? "collapsed" : ""}`}>
        <section className="shell-pane" aria-label="Linux webshell">
          <div className="pane-bar">
            <div>
              <span className="dot" /> <strong>Webshell</strong>
              <span className="muted"> / attach</span>
            </div>
            <button
              aria-expanded={!collapsed}
              aria-controls="shell-content"
              onClick={() => setCollapsed(!collapsed)}
            >
              {collapsed ? "Expand shell →" : "← Fold shell"}
            </button>
          </div>
          <div id="shell-content" className="shell-content" hidden={collapsed}>
            {!started ? (
              <div className="start-card">
                <span className="terminal-icon">❯_</span>
                <h2>Your own Linux playground</h2>
                <p>
                  Start a fresh Alpine VM. Setup installs Java, downloads the
                  latest Swapper release and attaches it to the example
                  application.
                </p>
                <label htmlFor="wisp">Network proxy (Wisp)</label>
                <input
                  id="wisp"
                  type="url"
                  value={wisp}
                  onChange={(e) => setWisp(e.target.value)}
                  spellCheck="false"
                />
                <button
                  className="primary"
                  disabled={loadingImage}
                  onClick={async () => {
                    if (!wisp.startsWith("wss://")) {
                      setError("Use a secure wss:// Wisp proxy URL");
                      return;
                    }
                    setError("");
                    setLoadingImage(true);
                    try {
                      const image = await fetch(`${base}distros/alpine.erofs`);
                      if (!image.ok) throw new Error(`Alpine image: HTTP ${image.status}`);
                      setDistroUrl(URL.createObjectURL(await image.blob()));
                    } catch (e) {
                      setError(e.message);
                    } finally {
                      setLoadingImage(false);
                    }
                  }}
                >
                  {loadingImage ? "Downloading Alpine…" : "Start playground"} <span>↗</span>
                </button>
                <small>
                  Use recent Chrome or Edge with WebAssembly JSPI.
                  <br />
                  First startup downloads Java and may take several minutes.
                  <br />
                  The public proxy carries guest network traffic.
                </small>
              </div>
            ) : (
              <UnkernelLinux
                ref={vm}
                instanceId={instance}
                distro="alpine"
                memoryMiB={1024}
                diskMiB={2048}
                persist={false}
                user="root"
                wisp={wisp}
                swUrl={`${base}vm-sw.js`}
                distroUrl={distroUrl}
                panels={["terminal", "ports"]}
                height="100%"
                onStatusChange={onStatus}
                initCommands={initCommands}
                initTypingDelay={0}
                initStopOnError
                onInitDone={(results) => {
                  if (results.some((r) => r.exitCode !== 0))
                    setError(
                      "Setup stopped or was skipped. Check the terminal and run: sh /mnt/demo/bootstrap.sh",
                    );
                }}
              />
            )}
          </div>
        </section>
        <section className="ui-pane" aria-label="Swapper Web UI">
          <div className="pane-bar">
            <div>
              <span className={`dot ${ready ? "green" : ""}`} />{" "}
              <strong>Swapper UI</strong>
              <span className="muted"> / :8000</span>
            </div>
            <div className="actions">
              <button disabled={!ready || calling} onClick={callExample}>
                {calling ? "Calling…" : "Call /hello"}
              </button>
              <button
                disabled={!ready}
                onClick={() => setFrame((v) => v + 1)}
                aria-label="Reload Swapper UI"
              >
                ↻
              </button>
              {ready && (
                <a href={mappedUrl(8000)} target="_blank" rel="noreferrer">
                  Open ↗
                </a>
              )}
            </div>
          </div>
          {response && (
            <div className="response" role="status">
              <span>GET /hello →</span> {response}
            </div>
          )}
          {ready ? (
            <iframe key={frame} title="Swapper Web UI" src={mappedUrl(8000)} />
          ) : (
            <div className="empty">
              <div className="orbit">⇄</div>
              <h2>
                {started
                  ? "Bringing your JVM to life"
                  : "The live UI appears here"}
              </h2>
              <p>
                {started
                  ? "Follow the setup in the webshell. This panel opens automatically once Swapper is attached and port 8000 is ready."
                  : "Boot Linux on the left. Once attached, explore the same Swapper UI you use locally."}
              </p>
              <div className="pipeline">
                <span>Alpine</span>
                <i>→</i>
                <span>Spring</span>
                <i>→</i>
                <span>Attach</span>
                <i>→</i>
                <span>Explore</span>
              </div>
            </div>
          )}
        </section>
      </main>
      <footer>
        <span>
          Everything runs on your device. Keep this tab open for mapped ports.
        </span>
        <span>Fresh session on reload · No server-side JVM</span>
      </footer>
    </div>
  );
}

createRoot(document.getElementById("root")).render(<App />);
