const base = import.meta.env?.BASE_URL;
const revision = import.meta.env?.VITE_DEMO_REVISION || "local";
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

export async function loadDistro(signal, onProgress) {
  const runtime = JSON.parse(await (await download("runtime.json", signal)).text());
  const path = "distros/alpine.erofs";
  const image = await download(path, signal, (bytes) => {
    onProgress({ bytes, total: runtime.sizes?.[path], completed: 0, count: 1 });
  });
  return { image, runtime };
}

export function planAssets(runtime, installed, latestTag) {
  const javaVersion = runtime.apkFiles.find((name) => name.startsWith("openjdk17-jre-headless-"));
  const demoVersion = runtime.demoHash || revision;
  const swapperTag = latestTag || installed.swapperTag || runtime.swapperTag;
  const paths = [];
  const metadata = {};
  if (!installed.hasJava || installed.javaVersion !== javaVersion) {
    paths.push(...runtime.apkFiles.map((name) => `apk/${name}`));
    metadata["java-version"] = javaVersion;
  }
  if (installed.demoVersion !== demoVersion) {
    paths.push("demo.jar");
    metadata["demo-version"] = demoVersion;
  }
  if (installed.swapperTag !== swapperTag) {
    metadata["swapper-version"] = swapperTag;
    if (swapperTag === runtime.swapperTag) paths.push("swapper.jar");
    else metadata["swapper-download-url"] =
      `https://github.com/sunwu51/swapper/releases/download/${encodeURIComponent(swapperTag)}/swapper.jar`;
  }
  return { paths, metadata };
}

export async function prepareDemo(runtime, installed, signal, onProgress) {
  const latest = await fetch("https://api.github.com/repos/sunwu51/swapper/releases/latest", {
    cache: "no-store",
    signal: AbortSignal.any([signal, AbortSignal.timeout(10000)]),
  }).then((r) => r.ok ? r.json() : null).catch(() => null);
  signal.throwIfAborted();
  const { paths, metadata } = planAssets(runtime, installed, latest?.tag_name);
  if (paths.length === 0) return metadata;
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
  const files = { ...metadata };
  await Promise.all(paths.map(async (path) => {
    const blob = await download(path, signal, (bytes) => {
      loaded.set(path, bytes);
      report();
    });
    const bytes = new Uint8Array(await blob.arrayBuffer());
    if (path.startsWith("apk/")) (files.apk ||= {})[path.slice(4)] = bytes;
    else files[path] = bytes;
    completed++;
    report(true);
  }));
  return files;
}
