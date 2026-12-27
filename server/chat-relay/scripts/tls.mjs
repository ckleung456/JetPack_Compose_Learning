#!/usr/bin/env node
// TLS helpers for chat-relay (needs `openssl` on the PATH for `dev`).
//
//   node scripts/tls.mjs pin <file>...   SHA-256 SPKI pin ("sha256/…") of each PEM certificate, public or private key
//   node scripts/tls.mjs dev [--renew]   a local test CA and server certificate for the app's staging build
//
// `dev` writes certs/ (git-ignored): ca.crt, ca.key, server.key, server.crt (for 10.0.2.2, 127.0.0.1 and localhost)
// and spare.key, a second key that is never served: its pin ships in the app as the backup, as in production. It then
// prints the lines for local.properties and the server's environment. Existing keys are kept; --renew issues a new
// server certificate for the same key, as a production renewal should (certbot --reuse-key), so the pins don't change.
import { spawnSync } from "node:child_process";
import { createHash, createPublicKey, X509Certificate } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const certs = join(root, "certs");

/** The pin OkHttp's CertificatePinner checks: base64 SHA-256 of the DER SubjectPublicKeyInfo. */
export function spkiPin(pem) {
  const text = pem.toString();
  const key = text.includes("CERTIFICATE") ? new X509Certificate(pem).publicKey : createPublicKey(pem);
  const der = key.export({ type: "spki", format: "der" });
  return `sha256/${createHash("sha256").update(der).digest("base64")}`;
}

function openssl(...args) {
  const run = spawnSync("openssl", args, { cwd: certs, encoding: "utf8" });
  if (run.error) throw new Error(`openssl not found on the PATH (${run.error.message})`);
  if (run.status !== 0) throw new Error(`openssl ${args[0]} failed:\n${run.stderr}`);
}

function dev(renew) {
  mkdirSync(certs, { recursive: true });
  const has = (f) => existsSync(join(certs, f));
  if (!has("ca.key") || !has("ca.crt")) {
    openssl("req", "-x509", "-newkey", "rsa:2048", "-nodes", "-sha256", "-days", "825",
      "-keyout", "ca.key", "-out", "ca.crt", "-subj", "/CN=chat-relay local test CA",
      "-addext", "basicConstraints=critical,CA:TRUE", "-addext", "keyUsage=critical,keyCertSign,cRLSign");
  }
  for (const key of ["server.key", "spare.key"]) {
    if (!has(key)) openssl("genpkey", "-algorithm", "EC", "-pkeyopt", "ec_paramgen_curve:P-256", "-out", key);
  }
  if (!has("server.crt") || renew) {
    writeFileSync(join(certs, "server.ext"), [
      "basicConstraints=CA:FALSE",
      "keyUsage=critical,digitalSignature",
      "extendedKeyUsage=serverAuth",
      "subjectAltName=IP:10.0.2.2,IP:127.0.0.1,DNS:localhost",
    ].join("\n"));
    openssl("req", "-new", "-key", "server.key", "-subj", "/CN=10.0.2.2", "-out", "server.csr");
    // Short-lived, like a real certificate (and Android rejects leaf certificates valid for over 825 days).
    openssl("x509", "-req", "-in", "server.csr", "-CA", "ca.crt", "-CAkey", "ca.key", "-CAcreateserial",
      "-sha256", "-days", "397", "-extfile", "server.ext", "-out", "server.crt");
  }
  const pins = ["server.key", "spare.key"].map((f) => spkiPin(readFileSync(join(certs, f))));
  const rel = (f) => join(certs, f).replaceAll("\\", "/");
  console.log(`Wrote ${rel("")} (git-ignored).

Server (https on :8443):
  TLS_CERT_PATH=${rel("server.crt")} TLS_KEY_PATH=${rel("server.key")} PORT=8443 npm run dev

local.properties, for the app's staging build (live key first, then the spare):
  STAGING_SERVER_PINS=${pins.join(",")}
  STAGING_CA_CERT=${rel("ca.crt")}`);
}

const [command, ...rest] = process.argv.slice(2);
if (command === "pin" && rest.length > 0) {
  for (const file of rest) console.log(`${spkiPin(readFileSync(file))}  ${file}`);
} else if (command === "dev") {
  dev(rest.includes("--renew"));
} else {
  console.error("usage: node scripts/tls.mjs pin <pem file>... | dev [--renew]");
  process.exit(2);
}
