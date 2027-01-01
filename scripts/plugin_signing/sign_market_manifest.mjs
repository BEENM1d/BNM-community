#!/usr/bin/env node
// Wrap and sign a plugin-market manifest.json with ECDSA P-256.
// Usage: node scripts/plugin_signing/sign_market_manifest.mjs <manifest.json> <private-key.pem> <key-id> [--out <file>]
import fs from "node:fs";
import path from "node:path";
import { createPrivateKey, sign } from "node:crypto";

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
const [manifestPath, privateKeyPath, keyId] = positional;
if (!manifestPath || !privateKeyPath || !keyId) {
  console.error("usage: sign_market_manifest.mjs <manifest.json> <private-key.pem> <key-id> [--out <file>]");
  process.exit(2);
}
const payloadText = fs.readFileSync(manifestPath, "utf8").trim();
JSON.parse(payloadText);
const message = Buffer.from(`bnm-market-v1\n${payloadText}`, "utf8");
const privateKey = createPrivateKey(fs.readFileSync(privateKeyPath, "utf8"));
const signature = sign("sha256", message, privateKey).toString("base64");
const payload = JSON.parse(payloadText);
const wrapped = {
  ...payload,
  schemaVersion: 1,
  payloadBase64: Buffer.from(payloadText, "utf8").toString("base64"),
  signature: {
    keyId,
    algorithm: "ecdsa-p256-sha256",
    signature,
  },
};
const target = outFile ? path.resolve(outFile) : manifestPath;
fs.writeFileSync(target, `${JSON.stringify(wrapped, null, 2)}\n`);
console.log(`signed market manifest=${target}`);
