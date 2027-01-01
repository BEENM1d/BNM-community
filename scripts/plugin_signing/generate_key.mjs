#!/usr/bin/env node
// Generate an ECDSA P-256 key pair and a matching BNM plugin trust-store file.
// Usage: node scripts/plugin_signing/generate_key.mjs <out-dir> <key-id> <publisher>
import fs from "node:fs";
import path from "node:path";
import { generateKeyPairSync } from "node:crypto";

const [outDir, keyId = "official.plugin.v1", publisher = "bnm"] = process.argv.slice(2);
if (!outDir) {
  console.error("usage: generate_key.mjs <out-dir> [key-id] [publisher]");
  process.exit(2);
}
fs.mkdirSync(outDir, { recursive: true });
const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
const publicPem = publicKey.export({ type: "spki", format: "pem" });
const privatePem = privateKey.export({ type: "pkcs8", format: "pem" });
fs.writeFileSync(path.join(outDir, "plugin-private.pem"), privatePem, { mode: 0o600 });
fs.writeFileSync(path.join(outDir, "plugin-public.pem"), publicPem);
const trustStore = {
  schemaVersion: 1,
  type: "bnm-plugin-trust-store",
  keys: [{
    keyId,
    publisherId: publisher,
    status: "active",
    publicKeySpkiPem: publicPem,
  }],
};
fs.writeFileSync(path.join(outDir, "plugin-trust.json"), `${JSON.stringify(trustStore, null, 2)}\n`);
console.log(`keyId=${keyId} publisher=${publisher}`);
console.log(`private=${path.join(outDir, "plugin-private.pem")}`);
console.log(`trustStore=${path.join(outDir, "plugin-trust.json")}`);
