#!/usr/bin/env node
// Sign every plugin directory whose plugin.json declares publisher === "bnm".
// Usage: node scripts/plugin_signing/sign_official_plugins.mjs <plugins-root> <private-key.pem> <key-id> [--apply]
// Without --apply it only lists candidates (dry run).
import fs from "node:fs";
import path from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const [rootArg, privateKey, keyId, ...rest] = process.argv.slice(2);
if (!rootArg || !privateKey || !keyId) {
  console.error("usage: sign_official_plugins.mjs <plugins-root> <private-key.pem> <key-id> [--apply]");
  process.exit(2);
}
const apply = rest.includes("--apply");
const root = path.resolve(rootArg);
const signer = path.join(path.dirname(fileURLToPath(import.meta.url)), "sign_plugin_package.mjs");
const candidates = [];
for (const entry of fs.readdirSync(root, { withFileTypes: true })) {
  if (!entry.isDirectory() || entry.name.startsWith(".")) continue;
  const dir = path.join(root, entry.name);
  const manifest = path.join(dir, "plugin.json");
  if (!fs.existsSync(manifest)) continue;
  try {
    const json = JSON.parse(fs.readFileSync(manifest, "utf8"));
    if (json.publisher === "bnm") candidates.push(dir);
  } catch {
    // ignore malformed manifests; installer verification reports them separately
  }
}
console.log(`official plugin candidates (publisher=bnm): ${candidates.length}`);
for (const dir of candidates) {
  console.log((apply ? "sign " : "dry-run ") + dir);
  if (!apply) continue;
  const r = spawnSync(process.execPath, [signer, dir, privateKey, keyId], { stdio: "inherit" });
  if (r.status !== 0) process.exit(r.status || 1);
}
if (!apply) console.log("pass --apply to write plugin.sig.json files");
