import assert from "node:assert/strict";
import test from "node:test";
import { planAssets } from "../src/download.js";

const manifest = {
  apkFiles: ["openjdk17-jre-headless-17.apk", "gcompat-1.apk"],
  demoHash: "demo-hash",
  swapperTag: "v1",
};
const saved = {
  hasJava: true,
  javaVersion: manifest.apkFiles[0],
  demoVersion: manifest.demoHash,
  swapperTag: manifest.swapperTag,
};

test("a new disk needs all installation assets", () => {
  assert.deepEqual(planAssets(manifest, {}, null).paths, [
    ...manifest.apkFiles.map((name) => `apk/${name}`),
    "demo.jar", "swapper.jar",
  ]);
});

test("an unchanged saved disk needs no downloads, even if release lookup fails", () => {
  for (const latest of ["v1", null]) {
    assert.deepEqual(planAssets(manifest, saved, latest), { paths: [], metadata: {} });
  }
});

test("a new Spring build only needs its JAR; a newer Swapper release is fetched by tag", () => {
  const plan = planAssets({ ...manifest, demoHash: "updated" }, saved, "v2");
  assert.deepEqual(plan.paths, ["demo.jar"]);
  assert.equal(plan.metadata["swapper-version"], "v2");
  assert.match(plan.metadata["swapper-download-url"], /\/v2\/swapper\.jar$/);
});
