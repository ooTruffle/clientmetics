#!/usr/bin/env node
// Command-line version of the /admin cape manager page. No dependencies - Node 18+.
//
//   node upload-cape.mjs <cape.png> [--id <id>] [--name <name>] [--fps <n>] [--smooth] [--anyone] [--allow <player> ...]
//   node upload-cape.mjs --edit <id> [--name <name>] [--fps <n>] [--smooth | --sharp] [--anyone | --only-allowed]
//                        [--enable | --disable] [--allow <player> ...] [--disallow <player> ...]
//   node upload-cape.mjs --delete <id>
//   node upload-cape.mjs --list
//
// A player is a Minecraft name or UUID. Allowed players and anyone-can-use capes show up in the
// wardrobe's Clientmetics tab, where players pick one to wear.
//
// Environment:
//   ADMIN_PASSWORD        the server's ADMIN_PASSWORD (required)
//   CLIENTMETICS_SERVER   default https://clientmetics.fluffykiwi.net
//   CF_ACCESS_CLIENT_ID, CF_ACCESS_CLIENT_SECRET
//                         a Cloudflare Access service token, when /admin* is behind Access
//
// A cape is the vanilla 64x32 cape layout at any scale (width a multiple of 64, height half of
// it), or several such frames stacked top to bottom for an animated cape (played at --fps,
// default 10). --smooth draws it blended between pixels instead of as sharp pixels (for soft or
// glowing art; --sharp turns that off again). The id defaults to the file name. Uploading an id again replaces its PNG and keeps
// its settings.

import { readFileSync } from "node:fs";
import { basename, extname } from "node:path";

const SERVER = (process.env.CLIENTMETICS_SERVER ?? "https://clientmetics.fluffykiwi.net").replace(/\/+$/, "");
const PASSWORD = process.env.ADMIN_PASSWORD ?? "";
const ACCESS_ID = process.env.CF_ACCESS_CLIENT_ID ?? "";
const ACCESS_SECRET = process.env.CF_ACCESS_CLIENT_SECRET ?? "";

function usage(message) {
  if (message) console.error(`Error: ${message}\n`);
  console.error(readFileSync(new URL(import.meta.url), "utf8")
    .split("\n").slice(1, 23).map((line) => line.replace(/^\/\/ ?/, "")).join("\n"));
  process.exit(message ? 1 : 0);
}

function parseArgs(argv) {
  const args = { allow: [], disallow: [] };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    const value = () => {
      if (i + 1 >= argv.length) usage(`${arg} needs a value`);
      return argv[++i];
    };
    switch (arg) {
      case "--id": args.id = value(); break;
      case "--name": args.name = value(); break;
      case "--fps": args.fps = Number(value()); break;
      case "--smooth": args.smooth = true; break;
      case "--sharp": args.smooth = false; break;
      case "--anyone": args.anyone = true; break;
      case "--only-allowed": args.anyone = false; break;
      case "--enable": args.enabled = true; break;
      case "--disable": args.enabled = false; break;
      case "--allow": case "--player": case "-p": args.allow.push(value()); break;
      case "--disallow": args.disallow.push(value()); break;
      case "--edit": args.edit = value(); break;
      case "--delete": args.delete = value(); break;
      case "--list": args.list = true; break;
      case "--help": case "-h": usage(); break;
      default:
        if (arg.startsWith("-")) usage(`unknown option ${arg}`);
        if (args.file) usage("only one PNG at a time");
        args.file = arg;
    }
  }
  return args;
}

async function call(method, path, body) {
  const headers = {
    Authorization: `Bearer ${PASSWORD}`,
    "Content-Type": "application/json",
    "User-Agent": "Clientmetics-upload-cape",
  };
  if (ACCESS_ID && ACCESS_SECRET) {
    headers["CF-Access-Client-Id"] = ACCESS_ID;
    headers["CF-Access-Client-Secret"] = ACCESS_SECRET;
  }
  const response = await fetch(`${SERVER}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    redirect: "manual", // Access answers a blocked request with a redirect to its login page.
  });
  const text = await response.text();
  const location = response.headers.get("location") ?? "";
  if ((response.status >= 300 && response.status < 400 && /cloudflareaccess\.com|cdn-cgi\/access/.test(location))
      || (response.status === 403 && /cloudflare access|cf-access/i.test(text))) {
    throw new Error(ACCESS_ID
      ? "Cloudflare Access rejected the service token - check CF_ACCESS_CLIENT_ID/SECRET, and that the Access app has a Service Auth policy that includes it"
      : "Cloudflare Access blocked the request - set CF_ACCESS_CLIENT_ID and CF_ACCESS_CLIENT_SECRET to an Access service token");
  }
  if (response.status >= 300 && response.status < 400) throw new Error(`${path} redirected to ${location || "somewhere"}`);
  let json;
  try {
    json = text ? JSON.parse(text) : {};
  } catch {
    json = { error: text.slice(0, 200) };
  }
  if (response.status === 401) throw new Error("the server rejected ADMIN_PASSWORD");
  if (response.status === 404 && json.error === "not found") {
    throw new Error("the server has no admin endpoints - is ADMIN_PASSWORD set where it runs?");
  }
  if (!response.ok) throw new Error(`${path} returned HTTP ${response.status}: ${json.error ?? text}`);
  return json;
}

const resolve = (player) => call("POST", "/admin/resolve", { player });
const who = (player) => player.name ?? player.uuid;

function print(cape) {
  const flags = [cape.enabled ? null : "DISABLED", cape.anyone ? "anyone can use it" : "allowed players only", cape.smooth ? "smooth" : null].filter(Boolean);
  console.log(`${cape.id}  "${cape.name}"  ${cape.width}x${cape.height}, ${cape.frames} frame(s)` +
    `${cape.frames > 1 ? ` at ${cape.fps} fps` : ""}  [${flags.join(", ")}]`);
  console.log(`    allowed: ${cape.allowed.length ? cape.allowed.map(who).join(", ") : "nobody"}`);
  console.log(`    wearing: ${cape.wearers.length ? cape.wearers.map(who).join(", ") : "nobody"}`);
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (!PASSWORD) usage("set ADMIN_PASSWORD to the server's admin password");

  if (args.list) {
    const { capes } = await call("GET", "/admin/capes");
    if (!capes.length) console.log("No capes uploaded yet.");
    capes.forEach(print);
    return;
  }
  if (args.delete) {
    await call("POST", "/admin/capes/delete", { id: args.delete });
    console.log(`Deleted ${args.delete} and took it off everyone wearing it.`);
    return;
  }

  let id;
  let body;
  if (args.edit) {
    id = args.edit;
    body = { id };
  } else {
    if (!args.file) usage();
    id = (args.id ?? basename(args.file, extname(args.file))).toLowerCase().replace(/[^a-z0-9_-]/g, "_").slice(0, 32);
    body = { id, png: readFileSync(args.file).toString("base64") };
  }
  for (const key of ["name", "fps", "smooth", "anyone", "enabled"]) if (args[key] !== undefined) body[key] = args[key];

  if (args.allow.length || args.disallow.length) {
    const { capes } = await call("GET", "/admin/capes");
    const allowed = new Map((capes.find((c) => c.id === id)?.allowed ?? []).map((p) => [p.uuid, p]));
    for (const player of args.allow) {
      const found = await resolve(player);
      allowed.set(found.uuid, found);
    }
    for (const player of args.disallow) allowed.delete((await resolve(player)).uuid);
    body.allowed = [...allowed.values()];
  }

  const { capes } = await call("POST", "/admin/capes", body);
  console.log(args.edit ? `Saved ${id}:` : `Uploaded ${id}:`);
  print(capes.find((c) => c.id === id));
}

main().catch((e) => {
  console.error(`Error: ${e.message}`);
  process.exitCode = 1;
});
