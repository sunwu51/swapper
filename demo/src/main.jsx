import React, { useCallback, useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import { UnkernelLinux } from "unkernel-linux-react";
import { prepareDemo } from "./download.js";
import bootstrap from "./bootstrap.sh?raw";
import "./style.css";

const base = import.meta.env.BASE_URL;
const initCommands = [
  "timeout 130 sh -c 'until test -f /mnt/demo/bootstrap.sh; do sleep 1; done'",
  "sh /mnt/demo/bootstrap.sh",
];

function App() {
  const vm = useRef(null);
  const boot = useRef(0);
  const [distroUrl, setDistroUrl] = useState(null);
  const assets = useRef(null);
  const download = useRef(null);
  const [downloading, setDownloading] = useState(false);
  const [progress, setProgress] = useState(null);
  const [mounted, setMounted] = useState(false);
  const mib = (bytes) => (bytes / 1024 ** 2).toFixed(1);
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
    setMounted(false);
    try {
      await controller.kernel.mount("/mnt/demo", { ...assets.current, "bootstrap.sh": bootstrap }, {
        readOnly: true,
        timeout: 120000,
      });
      setMounted(true);
    } catch (e) {
      setError(`Could not mount demo files: ${e.message}. Restart Alpine to retry.`);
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
            if (!cancelled) {
              setReady(true);
              setError("");
            }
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

  async function startDemo() {
    if (!wisp.startsWith("wss://")) {
      setError("Use a secure wss:// Wisp proxy URL");
      return;
    }
    const request = new AbortController();
    download.current = request;
    setError("");
    setProgress(null);
    setDownloading(true);
    try {
      const { image, files } = await prepareDemo(request.signal, setProgress);
      request.signal.throwIfAborted();
      assets.current = files;
      setDistroUrl(URL.createObjectURL(image));
    } catch (e) {
      if (!request.signal.aborted) setError(`${e.message}. Select Start playground to retry.`);
    } finally {
      request.abort();
      download.current = null;
      setDownloading(false);
    }
  }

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
            {error ? "Setup needs attention" : ready ? "Attached · ready" :
              downloading ? "Downloading assets…" : !started ? "Ready to boot" :
                status === "running" ? (mounted ? "Installing Java & attaching…" : "Mounting demo files…") :
                  "Booting Alpine…"}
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
      <details className="guide" open>
        <summary>Try it: observe a Spring method with Watch</summary>
        <p>After Swapper connects, open <strong>Watch</strong> and paste the signature below into <strong>Input the method signature</strong>. Leave the other fields as they are. Submit, then click <strong>Call /hello</strong> and check the log for the input and return value.</p>
        <dl>
          <dt>Signature</dt><dd><code>demo.DemoApplication#greet</code></dd>
          <dt>Class</dt><dd><code>demo.DemoApplication</code></dd>
          <dt>Method</dt><dd><code>greet</code></dd>
          <dt>Parameter</dt><dd><code>java.lang.String name</code> · example: <code>Swapper</code></dd>
          <dt>Returns</dt><dd><code>java.lang.String</code></dd>
          <dt>Request</dt><dd><code>GET /hello?name=Swapper</code> → <code>hello(String name)</code> → <code>greet(String name)</code></dd>
        </dl>
        <p>To change the greeting, open <strong>Change Body</strong>, paste the same signature, set parameter types to <code>java.lang.String</code>, choose <strong>Javassist</strong>, and submit <code>{'{ return "Hot swapped, " + $1; }'}</code>. After the success log appears, call <code>/hello</code> again.</p>
      </details>
      {error && (
        <div className="error" role="alert">
          {error}
        </div>
      )}
      <main className="workspace">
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
              {collapsed ? "Show shell ↓" : "Hide shell ↑"}
            </button>
          </div>
          {downloading && (
            <div className="download">
              <div className="download-label">
                <label htmlFor="download-progress">
                  {progress ? `${mib(progress.bytes)}${progress.total ? ` / ${mib(progress.total)}` : ""} MiB · ${progress.completed}/${progress.count} files` : "Checking which files to download…"}
                </label>
                <button onClick={() => download.current?.abort()}>Cancel download</button>
              </div>
              <progress id="download-progress" max={progress?.total ?? undefined}
                value={progress?.total ? Math.min(progress.bytes, progress.total) : undefined} />
            </div>
          )}
          <div id="shell-content" className={started ? "shell-content terminal" : "shell-content"} hidden={collapsed}>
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
                  disabled={downloading}
                  onClick={startDemo}
                >
                  {downloading ? "Downloading assets…" : "Start playground"} <span>↗</span>
                </button>
                <small>
                  Use recent Chrome or Edge with WebAssembly JSPI.
                  <br />
                  First startup downloads about 100 MiB and may take several minutes.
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
                    setError((previous) => previous || (mounted
                      ? "Setup stopped. Check the terminal and run: sh /mnt/demo/bootstrap.sh"
                      : "Setup stopped before the files were mounted. Restart Alpine to retry."));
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
                  : "Start the playground above. Once attached, explore the same Swapper UI you use locally."}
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
