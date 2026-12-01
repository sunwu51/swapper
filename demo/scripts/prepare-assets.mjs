import { createHash } from "node:crypto";
import { createRequire } from "node:module";
import { mkdir, copyFile, readFile, stat, writeFile } from "node:fs/promises";
const require = createRequire(import.meta.url);
const publicDir = new URL("../public/", import.meta.url);
await mkdir(new URL("distros/", publicDir), { recursive: true });
await copyFile(
  require.resolve("unkernel-linux-react/vm-sw.js"),
  new URL("vm-sw.js", publicDir),
);
const version = require("unkernel/package.json").version;
for (const name of ["alpine.erofs", "distros.json"]) {
  const url = `https://github.com/pithings/unkernel/releases/download/v${version}/${name}`;
  const response = await fetch(url);
  if (!response.ok) throw new Error(`${url}: ${response.status}`);
  await writeFile(
    new URL(`distros/${name}`, publicDir),
    Buffer.from(await response.arrayBuffer()),
  );
  console.log(`Downloaded ${name} (${version})`);
}

// Download packages on the build host. Guest-side HTTPS decryption under CPU
// emulation is far slower than the browser fetching the same signed APK files.
import { execFileSync } from "node:child_process";
import { readdir, rm } from "node:fs/promises";
import { fileURLToPath } from "node:url";
const apkDir = new URL("apk/", publicDir);
await rm(apkDir, { recursive: true, force: true });
await mkdir(apkDir, { recursive: true });
execFileSync(
  "docker",
  [
    "run",
    "--rm",
    "-v",
    `${fileURLToPath(apkDir)}:/packages`,
    "alpine:3.24",
    "sh",
    "-ec",
    "apk --arch aarch64 --keys-dir /usr/share/apk/keys/aarch64 update; apk --keys-dir /usr/share/apk/keys/aarch64 fetch --recursive --arch aarch64 --output /packages openjdk17-jre-headless curl gcompat",
  ],
  { stdio: "inherit" },
);
const apkFiles = (await readdir(apkDir))
  .filter((name) => name.endsWith(".apk"))
  .sort();
for (const required of ['openjdk17-jre-headless-', 'curl-', 'gcompat-']) {
  if (!apkFiles.some(name => name.startsWith(required))) {
    throw new Error(`APK fetch did not produce ${required}; refusing to publish an incomplete runtime`);
  }
}
const releaseResponse = await fetch(
  "https://api.github.com/repos/sunwu51/swapper/releases/latest",
  { headers: process.env.GITHUB_TOKEN ? { Authorization: `Bearer ${process.env.GITHUB_TOKEN}` } : {} },
);
if (!releaseResponse.ok)
  throw new Error(`GitHub release lookup: ${releaseResponse.status}`);
const release = await releaseResponse.json();
const asset = release.assets.find((a) => a.name === "swapper.jar");
if (!asset) throw new Error("Latest release has no swapper.jar");
const jarResponse = await fetch(asset.browser_download_url);
if (!jarResponse.ok) throw new Error(`Swapper download: ${jarResponse.status}`);
await writeFile(
  new URL("swapper.jar", publicDir),
  Buffer.from(await jarResponse.arrayBuffer()),
);
const paths = ["distros/alpine.erofs", "demo.jar", "swapper.jar", ...apkFiles.map((name) => `apk/${name}`)];
const sizes = Object.fromEntries(await Promise.all(paths.map(async (path) => [
  path, (await stat(new URL(path, publicDir))).size,
])));
const demoHash = createHash("sha256").update(await readFile(new URL("demo.jar", publicDir))).digest("hex");
await writeFile(
  new URL("runtime.json", publicDir),
  JSON.stringify({ apkFiles, sizes, demoHash, swapperTag: release.tag_name }),
);
console.log(
  `Prepared ${apkFiles.length} signed APKs and Swapper ${release.tag_name}`,
);
