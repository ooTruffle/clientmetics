#!/usr/bin/env node
// Deploys this folder to the machine that runs the Clientmetics server, then restarts it with pm2.
// No dependencies - Node 18+, plus ssh and tar (both come with Windows 10+ and Git for Windows).
//
//   node deploy.mjs              upload what changed since the last deploy, restart, check /health
//   node deploy.mjs --dry-run    only list what would be uploaded or deleted
//   node deploy.mjs --all        upload every file, changed or not
//   node deploy.mjs --no-restart upload without restarting
//
// Settings are in deploy.config.json next to this file (copy deploy.config.example.json):
//   host  the server's address            user  the SSH user
//   dir   the folder server.mjs lives in   pm2   the pm2 process name
//   port  the server's PORT, for the health check (default 8788)
//
// The server's own data is never uploaded, overwritten or deleted: colours.json, extras.json, grants.json,
// capes.json, capes/, items.json and items/ (what the admin page uploads), limits.json, plus anything else in
// KEEP below. Files deleted here are deleted there too, but only ones an earlier deploy put there
// (it keeps a list in .deploy-manifest.json on the server). The server's environment (ADMIN_PASSWORD and so on)
// stays whatever pm2 already has.
//
// Files it replaces or deletes are copied to .deploy-backup/ on the server first. If the server
// doesn't answer /health within 15 s of the restart, they're put back, new files are removed, and
// the old version is restarted.

import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { mkdtempSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, relative, sep } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = fileURLToPath(new URL(".", import.meta.url));
const MANIFEST = ".deploy-manifest.json";
// Never uploaded: the server's data, this script's own files, and clutter.
const KEEP = [
  /^colours\.json$/, /^grants\.json$/, /^extras\.json$/, /^capes\.json$/, /^capes\//, /^items\.json$/, /^items\//, /^history\.json$/, /^announced\.json$/, /^limits\.json$/,
  /^deploy\.mjs$/, /^deploy\.config(\.example)?\.json$/, /^\.deploy-manifest\.json$/, /^\.deploy-backup\//,
  /\.tmp$/, /\.log$/, /(^|\/)node_modules\//, /(^|\/)\.git\//, /(^|\/)\.DS_Store$/, /(^|\/)Thumbs\.db$/,
];

const args = new Set(process.argv.slice(2));
for (const arg of args) {
  if (!["--dry-run", "--all", "--no-restart", "--help", "-h"].includes(arg)) fail(`unknown option ${arg}`);
}
if (args.has("--help") || args.has("-h")) {
  console.log(readFileSync(new URL(import.meta.url), "utf8").split("\n").slice(1, 20)
    .map((line) => line.replace(/^\/\/ ?/, "")).join("\n"));
  process.exit(0);
}

function fail(message) {
  console.error(`Error: ${message}`);
  process.exit(1);
}

function loadConfig() {
  let config;
  try {
    config = JSON.parse(readFileSync(join(HERE, "deploy.config.json"), "utf8"));
  } catch (e) {
    fail(e.code === "ENOENT"
      ? "no deploy.config.json - copy deploy.config.example.json to it and fill it in"
      : `deploy.config.json: ${e.message}`);
  }
  for (const key of ["host", "user", "dir", "pm2"]) {
    if (typeof config[key] !== "string" || !config[key].trim()) fail(`deploy.config.json needs "${key}"`);
  }
  if (!config.dir.startsWith("/")) fail(`"dir" must be an absolute path on the server, like /opt/clientmetics`);
  if (!/^[\w.@-]+$/.test(config.user) || !/^[\w.:-]+$/.test(config.host)) fail(`"user" or "host" has odd characters`);
  config.port = Number(config.port ?? 8788);
  return config;
}

// Every file to deploy, as path -> sha256, with / separators.
function localFiles() {
  const out = {};
  const walk = (dir) => {
    for (const entry of readdirSync(dir, { withFileTypes: true })) {
      const full = join(dir, entry.name);
      const name = relative(HERE, full).split(sep).join("/");
      if (entry.isDirectory()) {
        if (!KEEP.some((re) => re.test(`${name}/`))) walk(full);
      } else if (entry.isFile() && !KEEP.some((re) => re.test(name))) {
        out[name] = createHash("sha256").update(readFileSync(full)).digest("hex");
      }
    }
  };
  walk(HERE);
  return out;
}

const quote = (text) => `'${String(text).replace(/'/g, `'\\''`)}'`;

// Runs a script on the server in a login shell (so pm2 and node from nvm are on PATH), with
// `input` (a stream or nothing) as its stdin. Resolves with its stdout.
function remote(config, script, input) {
  const encoded = Buffer.from(script).toString("base64");
  return new Promise((resolve, reject) => {
    const child = spawn("ssh", [
      "-o", "ConnectTimeout=10",
      `${config.user}@${config.host}`,
      `bash -lc "$(echo ${encoded} | base64 -d)"`,
    ], { stdio: [input ? "pipe" : "ignore", "pipe", "inherit"] });
    let out = "";
    child.stdout.on("data", (chunk) => {
      out += chunk;
    });
    child.on("error", (e) => reject(new Error(`couldn't run ssh: ${e.message}`)));
    child.on("close", (code) => (code === 0 ? resolve(out) : reject(new Error(`the server's commands failed (exit ${code})`))));
    if (input) input(child.stdin);
  });
}

function tarTo(stdin, files, extraDir) {
  // ustar: plain headers that GNU tar on Linux reads without warnings.
  const tar = spawn("tar", ["-c", "--format", "ustar", "-f", "-", "-C", HERE, ...files, "-C", extraDir, MANIFEST],
    { stdio: ["ignore", "pipe", "inherit"] });
  tar.on("error", (e) => {
    console.error(`Error: couldn't run tar: ${e.message}`);
    stdin.destroy();
  });
  tar.stdout.pipe(stdin);
}

async function main() {
  const config = loadConfig();
  const target = `${config.user}@${config.host}:${config.dir}`;
  const local = localFiles();

  console.log(`Checking ${target} ...`);
  const previousText = await remote(config, `cat ${quote(`${config.dir}/${MANIFEST}`)} 2>/dev/null || true`);
  let previous = {};
  try {
    previous = previousText.trim() ? JSON.parse(previousText) : {};
  } catch {
    console.warn("The server's deploy list is unreadable; uploading everything.");
  }
  const changed = Object.keys(local).filter((name) => args.has("--all") || previous[name] !== local[name]).sort();
  // Only files an earlier deploy put there, and never the server's data.
  const removed = Object.keys(previous).filter((name) => !(name in local) && !KEEP.some((re) => re.test(name))).sort();

  for (const name of changed) console.log(`  ${name in previous ? "update" : "new   "} ${name}`);
  for (const name of removed) console.log(`  delete ${name}`);
  if (!changed.length && !removed.length) console.log("  Nothing changed.");
  if (args.has("--dry-run")) return;
  if (!changed.length && !removed.length && args.has("--no-restart")) return;

  const dir = quote(config.dir);
  const name = quote(config.pm2);
  const words = (list) => list.map(quote).join(" ");
  const added = changed.filter((file) => !(file in previous));
  const steps = [
    `set -e`, `mkdir -p ${dir}`, `cd ${dir}`,
    // Back up everything this deploy replaces or deletes, for a rollback.
    `rm -rf .deploy-backup && mkdir .deploy-backup`,
    `for f in ${words([...changed, ...removed, MANIFEST])}; do`,
    `  if [ -e "$f" ]; then mkdir -p ".deploy-backup/$(dirname "$f")"; cp -p "$f" ".deploy-backup/$f"; fi; done`,
    // -m: files get the server's time, not this machine's (whose clock may be ahead).
    `tar -xmf - --no-same-owner`,
  ];
  if (removed.length) steps.push(`rm -f -- ${words(removed)}`);
  if (!args.has("--no-restart")) {
    steps.push(
      // nvm (and similar) are usually only set up in .bashrc for interactive shells: load them here.
      `export NVM_DIR="\${NVM_DIR:-$HOME/.nvm}"`,
      `if ! command -v pm2 >/dev/null && [ -s "$NVM_DIR/nvm.sh" ]; then . "$NVM_DIR/nvm.sh" >/dev/null; fi`,
      `export PATH="$PATH:$HOME/.npm-global/bin:$HOME/.volta/bin:$HOME/.bun/bin:/usr/local/bin"`,
      `command -v pm2 >/dev/null || { echo "Can't find pm2 for ${config.user} (looked on PATH and in nvm)" >&2; exit 1; }`,
      `command -v node >/dev/null || { echo "Can't find node for ${config.user} (looked on PATH and in nvm)" >&2; exit 1; }`,
      `restart() {`,
      `  if pm2 describe ${name} >/dev/null 2>&1; then pm2 restart ${name}; else`,
      `    echo "No pm2 process called ${config.pm2}: starting it without any environment variables (set ADMIN_PASSWORD and pm2 save yourself)" >&2`,
      `    pm2 start server.mjs --name ${name}; fi`,
      `}`,
      // Up to 15 s for it to answer /health.
      `healthy() {`,
      `  for i in $(seq 1 15); do`,
      `    if node -e "fetch('http://127.0.0.1:${config.port}/health').then(r => process.exit(r.ok ? 0 : 1), () => process.exit(1))"; then return 0; fi`,
      `    sleep 1; done; return 1`,
      `}`,
      `set +e`,
      `restart`,
      `if healthy; then pm2 save >/dev/null; echo HEALTHY; exit 0; fi`,
      `echo "It didn't answer /health on port ${config.port}. Last log lines:" >&2`,
      `pm2 logs ${name} --lines 20 --nostream >&2`,
      `echo "Rolling back to the previous version ..." >&2`,
      added.length ? `rm -f -- ${words(added)}` : `true`,
      `[ -e .deploy-backup/${MANIFEST} ] || rm -f ${MANIFEST}`,
      `cp -pR .deploy-backup/. .`,
      `restart`,
      `if healthy; then echo "Rolled back: the previous version is running again." >&2; else echo "Rolled back, but the previous version isn't answering /health either." >&2; fi`,
      `exit 1`,
    );
  }

  const temp = mkdtempSync(join(tmpdir(), "clientmetics-deploy-"));
  try {
    writeFileSync(join(temp, MANIFEST), JSON.stringify(local, null, 2));
    console.log(`Uploading ${changed.length} file(s)${args.has("--no-restart") ? "" : ` and restarting ${config.pm2}`} ...`);
    const output = await remote(config, steps.join("\n"), (stdin) => tarTo(stdin, changed, temp));
    if (!args.has("--no-restart")) {
      process.stdout.write(output.replace(/^HEALTHY\s*$/m, "").replace(/\n{3,}/g, "\n\n"));
      console.log(output.includes("HEALTHY") ? `Done: ${config.pm2} restarted and answering /health.` : "Done.");
    } else {
      console.log("Done (not restarted).");
    }
  } finally {
    rmSync(temp, { recursive: true, force: true });
  }
}

main().catch((e) => fail(e.message));
