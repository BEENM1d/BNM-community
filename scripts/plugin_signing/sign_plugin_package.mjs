#!/usr/bin/env node
// Sign a BNM plugin directory (plugin.json + whole tree) with ECDSA P-256.
// Usage: node scripts/plugin_signing/sign_plugin_package.mjs <plugin-dir> <private-key.pem> <key-id> [--out <file>]
import fs from "node:fs";
import path from "node:path";
import { createHash, createPrivateKey, sign } from "node:crypto";

const args = process.argv.slice(2);
let outFile = null;
const positional = [];
for (let i = 0; i < args.length; i += 1) {
  if (args[i] === "--out") {
    outFile = args[i + 1];
    i += 1;
  } else {
    positional.push(args[i]);
  }
}
const [pluginDir, privateKeyPath, keyId] = positional;
if (!pluginDir || !privateKeyPath || !keyId) {
  console.error("usage: sign_plugin_package.mjs <plugin-dir> <private-key.pem> <key-id> [--out <file>]");
  process.exit(2);
}
const root = fs.realpathSync(pluginDir);
const manifestPath = path.join(root, "plugin.json");
if (!fs.existsSync(manifestPath)) {
  console.error("plugin.json not found");
  process.exit(1);
}
const manifestBytes = fs.readFileSync(manifestPath);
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
const message = Buffer.from(`bnm-plugin-v2\n${manifestSha256}\n${treeSha256}`, "utf8");
const privateKey = createPrivateKey(fs.readFileSync(privateKeyPath, "utf8"));
const signature = sign("sha256", message, privateKey).toString("base64");
const envelope = {
  schemaVersion: 1,
  type: "bnm-plugin-signature",
  algorithm: "ecdsa-p256-sha256",
  keyId,
  publisher: manifest.publisher || "",
  manifestSha256,
  treeSha256,
  signature,
};
const target = outFile ? path.resolve(outFile) : path.join(root, "plugin.sig.json");
fs.mkdirSync(path.dirname(target), { recursive: true });
fs.writeFileSync(target, `${JSON.stringify(envelope, null, 2)}\n`);
console.log(`signed=${target}`);
console.log(`manifestSha256=${manifestSha256}`);
console.log(`treeSha256=${treeSha256}`);
console.log(`files=${files.length}`);
