#!/usr/bin/env node
// Verify a BNM plugin directory signature using a trust-store JSON file.
// Usage: node scripts/plugin_signing/verify_plugin_package.mjs <plugin-dir> <trust-store.json>
import fs from "node:fs";
import path from "node:path";
import { createHash, createPublicKey, verify } from "node:crypto";

const [pluginDir, trustPath] = process.argv.slice(2);
if (!pluginDir || !trustPath) {
  console.error("usage: verify_plugin_package.mjs <plugin-dir> <trust-store.json>");
  process.exit(2);
}
const root = fs.realpathSync(pluginDir);
const manifestBytes = fs.readFileSync(path.join(root, "plugin.json"));
const manifest = JSON.parse(manifestBytes.toString("utf8"));
const manifestSha256 = createHash("sha256").update(manifestBytes).digest("hex");
function walk(dir, rel = "") {
  const out = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const abs = path.join(dir, entry.name);
    const relPath = rel ? `${rel}/${entry.name}` : entry.name;
    const st = fs.lstatSync(abs);
    if (st.isSymbolicLink()) throw new Error(`symlink rejected: ${relPath}`);
    if (entry.isDirectory()) out.push(...walk(abs, relPath));
    else if (entry.isFile()) out.push({ rel: relPath, abs, size: st.size });
  }
  return out;
}
const files = walk(root)
  .filter((f) => f.rel !== "plugin.sig.json")
  .sort((a, b) => (a.rel < b.rel ? -1 : a.rel > b.rel ? 1 : 0));
const treeHash = createHash("sha256");
treeHash.update(Buffer.from("bnm-plugin-tree-v1\n", "utf8"));
for (const file of files) {
  const digest = createHash("sha256").update(fs.readFileSync(file.abs)).digest("hex");
  treeHash.update(Buffer.from(`${file.rel}\0${file.size}\0${digest}\n`, "utf8"));
}
const treeSha256 = treeHash.digest("hex");
const envelope = JSON.parse(fs.readFileSync(path.join(root, "plugin.sig.json"), "utf8"));
const trust = JSON.parse(fs.readFileSync(trustPath, "utf8"));
const record = (trust.keys || []).find((k) => k.keyId === envelope.keyId);
function fail(message) {
  console.error("FAIL: " + message);
  process.exit(1);
}
if (!record) fail("unknown keyId");
if (record.status !== "active") fail("key status is not active");
if (record.publisherId !== manifest.publisher) fail("publisher mismatch");
if (envelope.publisher !== manifest.publisher) fail("envelope publisher mismatch");
if (envelope.manifestSha256 !== manifestSha256) fail("manifest hash mismatch");
if (envelope.treeSha256 !== treeSha256) fail("tree hash mismatch");
const message = Buffer.from(`bnm-plugin-v2\n${manifestSha256}\n${treeSha256}`, "utf8");
const publicKey = createPublicKey(record.publicKeySpkiPem);
const ok = verify("sha256", message, publicKey, Buffer.from(envelope.signature, "base64"));
if (!ok) fail("signature verification failed");
console.log(`OK keyId=${envelope.keyId} publisher=${manifest.publisher} files=${files.length}`);
