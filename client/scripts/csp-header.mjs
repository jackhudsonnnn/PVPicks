// Writes Caddy's Content-Security-Policy header for this build (client/Dockerfile runs it after `npm run build`).
// The shell page inlines two small router scripts; they're allowed by their SHA-256 hashes, so no other inline script
// can run. Every other script is a same-origin file. Styles keep 'unsafe-inline' (components set style attributes).
// GIFs come from Tenor and GIPHY, fonts from Google Fonts; the API and WebSocket are same-origin.
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";

const shell = readFileSync(process.argv[2] ?? ".output/public/_shell.html", "utf8");
const inline = [...shell.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map(
  (m) => m[1],
);
if (inline.length === 0)
  throw new Error("no inline scripts found in the shell page: check the build output");
// Hash the text the browser runs: HTML parsing turns a NUL into U+FFFD, and the router's serialized match ids
// carry a raw NUL as a separator.
const asParsed = (body) => body.replace(/\0/g, "\uFFFD");
const hashes = inline.map(
  (body) => `'sha256-${createHash("sha256").update(asParsed(body), "utf8").digest("base64")}'`,
);

const policy = [
  "default-src 'self'",
  `script-src 'self' ${hashes.join(" ")}`,
  "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
  "font-src 'self' https://fonts.gstatic.com",
  "img-src 'self' data: blob: https://media.giphy.com https://media.tenor.com",
  "media-src 'self' https://media.giphy.com https://media.tenor.com",
  "connect-src 'self'",
  "object-src 'none'",
  "base-uri 'none'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join("; ");

process.stdout.write(`header Content-Security-Policy "${policy}"\n`);
