const base = import.meta.env.BASE_URL;
const revision = import.meta.env.VITE_DEMO_REVISION || "local";
const assetUrl = (path) => `${base}${path}?v=${encodeURIComponent(revision)}`;

async function download(path, signal, update = () => {}) {
  const request = new AbortController();
  const abort = () => request.abort(signal.reason);
  signal.addEventListener("abort", abort, { once: true });
  let timer;
  const resetTimeout = () => {
    clearTimeout(timer);
    timer = setTimeout(() => request.abort(new Error(`No download activity for 60 seconds: ${path}`)), 60000);
  };
  try {
    signal.throwIfAborted();
    resetTimeout();
    const res = await fetch(assetUrl(path), { signal: request.signal });
    if (!res.ok) throw new Error(`Asset ${path}: HTTP ${res.status}`);
    const reader = res.body.getReader();
    const chunks = [];
    let bytes = 0;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      resetTimeout();
      chunks.push(value);
      bytes += value.byteLength;
      update(bytes);
    }
    return new Blob(chunks);
  } catch (error) {
    throw request.signal.reason ?? error;
  } finally {
    clearTimeout(timer);
    signal.removeEventListener("abort", abort);
  }
}

export async function prepareDemo(signal, onProgress) {
  const runtime = JSON.parse(await (await download("runtime.json", signal)).text());
  const latest = await fetch("https://api.github.com/repos/sunwu51/swapper/releases/latest", {
    cache: "no-store",
    signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
  }).then((r) => r.ok ? r.json() : null).catch(() => null);
  signal.throwIfAborted();
  const paths = ["distros/alpine.erofs", "demo.jar", ...runtime.apkFiles.map((name) => `apk/${name}`)];
  if (latest?.tag_name === runtime.swapperTag) paths.push("swapper.jar");
  const total = paths.every((path) => runtime.sizes?.[path] > 0)
    ? paths.reduce((sum, path) => sum + runtime.sizes[path], 0)
    : null;
  const loaded = new Map();
  let completed = 0;
  let lastUpdate = -Infinity;
  function report(force = false) {
    const now = performance.now();
    if (!force && now - lastUpdate < 150) return;
    lastUpdate = now;
    const bytes = [...loaded.values()].reduce((sum, value) => sum + value, 0);
    onProgress({ bytes, total, completed, count: paths.length });
  }
  report(true);
  const results = await Promise.all(paths.map(async (path) => {
    const blob = await download(path, signal, (bytes) => {
      loaded.set(path, bytes);
      report();
    });
    completed++;
    report(true);
    return path === "distros/alpine.erofs" ? blob : new Uint8Array(await blob.arrayBuffer());
  }));
  const [image, jar, ...rest] = results;
  const files = {
    "demo.jar": jar,
    apk: Object.fromEntries(runtime.apkFiles.map((name, i) => [name, rest[i]])),
  };
  if (paths.at(-1) === "swapper.jar") files["swapper.jar"] = rest.at(-1);
  return { image, files };
}
