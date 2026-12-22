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
  assert.deepEqual(planAssets(manifest, {}).paths, [
    ...manifest.apkFiles.map((name) => `apk/${name}`),
    "demo.jar", "swapper.jar",
  ]);
});

test("an unchanged saved disk needs no downloads", () => {
  assert.deepEqual(planAssets(manifest, saved), { paths: [], metadata: {} });
});

test("a new Spring build only needs its JAR", () => {
  assert.deepEqual(planAssets({ ...manifest, demoHash: "updated" }, saved).paths, ["demo.jar"]);
});

test("a saved disk switches to the deployed Swapper release", () => {
  assert.deepEqual(planAssets({ ...manifest, swapperTag: "v2" }, saved), {
    paths: ["swapper.jar"],
    metadata: { "swapper-version": "v2" },
  });
});
