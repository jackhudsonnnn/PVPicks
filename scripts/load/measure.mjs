#!/usr/bin/env node
// Dev only: measures read cost and realtime fan-out at the limits (docs/site/performance.md). No dependencies.
//
//   node scripts/load/measure.mjs reads            # time the reads Home makes, as cap_viewer (100 tables)
//   node scripts/load/measure.mjs fanout [sockets] # one member chats in the 500-member table; count deliveries
//
// Needs the dev stack and scripts/load/seed-cap.sql. Talks to the backend directly (PVPICKS_BACKEND, default
// http://127.0.0.1:8090) with the dev origin, signing in through the dev-only POST /dev/demo/sign-in.

const BACKEND = process.env.PVPICKS_BACKEND ?? "http://127.0.0.1:8090";
const ORIGIN = process.env.PVPICKS_ORIGIN ?? "http://127.0.0.1:5173";
const VIEWER = "00000000-0000-4000-8000-00000000c000";
const BIG_TABLE = "00000000-0000-4000-9000-000000000001";
const member = (i) => `00000000-0000-4000-8000-${i.toString(16).padStart(12, "0")}`;

function cookies(response, jar) {
  for (const line of response.headers.getSetCookie()) {
    const [pair] = line.split(";");
    const [name, value] = pair.split("=");
    jar.set(name, value);
  }
}
const header = (jar) => [...jar].map(([name, value]) => `${name}=${value}`).join("; ");

async function csrf(jar) {
  const response = await fetch(`${BACKEND}/auth/csrf`, { headers: { Cookie: header(jar) } });
  cookies(response, jar);
  return (await response.json()).token;
}

async function signIn(userId) {
  const jar = new Map();
  const token = await csrf(jar);
  const response = await fetch(`${BACKEND}/dev/demo/sign-in`, {
    method: "POST",
    headers: {
      Origin: ORIGIN,
      Cookie: header(jar),
      "X-CSRF-TOKEN": token,
      "Idempotency-Key": crypto.randomUUID(),
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ userId }),
  });
  if (response.status !== 204) throw new Error(`sign-in ${userId}: ${response.status}`);
  cookies(response, jar);
  return { jar, token: await csrf(jar) };
}

async function get(session, path) {
  const started = performance.now();
  const response = await fetch(`${BACKEND}${path}`, { headers: { Cookie: header(session.jar) } });
  await response.arrayBuffer();
  return { status: response.status, ms: performance.now() - started };
}

const percentile = (values, p) => values.toSorted((a, b) => a - b)[Math.min(values.length - 1, Math.floor(values.length * p))];

async function reads() {
  const session = await signIn(VIEWER);
  const paths = [
    "/me/bets?status=ACTIVE",
    "/me/bets?status=PENDING",
    "/me/bets?status=SETTLED",
    `/tables/${BIG_TABLE}/bets`,
    "/tables",
    "/me/balance",
    "/me/chat/latest",
  ];
  console.log("path".padEnd(46), "p50 ms".padStart(8), "p95 ms".padStart(8), "status");
  for (const path of paths) {
    await get(session, path); // warm up
    const runs = [];
    let status = 0;
    for (let i = 0; i < 20; i++) {
      const result = await get(session, path);
      runs.push(result.ms);
      status = result.status;
    }
    console.log(path.padEnd(46), percentile(runs, 0.5).toFixed(1).padStart(8), percentile(runs, 0.95).toFixed(1).padStart(8), status);
  }
}

/** A STOMP connection like the browser's: session and CSRF cookies, the dev origin, CSRF on CONNECT. */
function stomp(session, destinations) {
  return new Promise((resolve, reject) => {
    const ws = new WebSocket(`${BACKEND.replace(/^http/, "ws")}/ws`, {
      headers: { Origin: ORIGIN, Cookie: header(session.jar) },
    });
    const received = [];
    ws.onopen = () => ws.send(`CONNECT\naccept-version:1.2\nheart-beat:0,0\nX-CSRF-TOKEN:${session.token}\n\n\0`);
    ws.onerror = (event) => reject(new Error(`socket: ${event.message ?? event.type}`));
    ws.onmessage = ({ data }) => {
      const frame = String(data);
      if (frame.startsWith("CONNECTED")) {
        destinations.forEach((destination, i) => ws.send(`SUBSCRIBE\nid:s${i}\ndestination:${destination}\n\n\0`));
        resolve({ ws, received });
      } else if (frame.startsWith("MESSAGE")) {
        received.push(JSON.parse(frame.slice(frame.indexOf("\n\n") + 2).replace(/\0$/, "")));
      } else if (frame.startsWith("ERROR")) {
        reject(new Error(frame.split("\n").find((line) => line.startsWith("message:")) ?? "ERROR"));
      }
    };
  });
}

async function fanout(count = 100) {
  // Watchers subscribe as Home does; the personal feed is enough once Home listens there.
  const destinations = (process.env.FEEDS ?? "personal").split(",").map((feed) =>
    feed === "personal" ? "/user/queue/me" : `/user/queue/tables/${BIG_TABLE}/${feed}`);
  const watchers = [];
  for (let i = 1; i <= count; i++) watchers.push(await stomp(await signIn(member(i)), destinations));
  const sender = await signIn(VIEWER);
  await new Promise((done) => setTimeout(done, 1000));
  const messages = Number(process.env.MESSAGES ?? 20);
  const started = performance.now();
  for (let i = 0; i < messages; i++) {
    const response = await fetch(`${BACKEND}/tables/${BIG_TABLE}/messages`, {
      method: "POST",
      headers: {
        Origin: ORIGIN,
        Cookie: header(sender.jar),
        "X-CSRF-TOKEN": sender.token,
        "Idempotency-Key": crypto.randomUUID(),
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ kind: "text", text: `load ${i}` }),
    });
    if (!response.ok) console.log("chat", response.status, await response.text());
  }
  const sending = performance.now() - started;
  await new Promise((done) => setTimeout(done, 3000));
  const delivered = watchers.map((watcher) => watcher.received.length);
  const total = delivered.reduce((a, b) => a + b, 0);
  console.log(`${messages} chat messages in ${(sending / 1000).toFixed(1)} s to ${count} watchers (${destinations.join(", ")})`);
  console.log(`invalidations delivered: ${total} (${(total / count).toFixed(1)} per watcher, min ${Math.min(...delivered)}, max ${Math.max(...delivered)})`);
  watchers.forEach((watcher) => watcher.ws.close());
}

const [command, argument] = process.argv.slice(2);
if (command === "reads") await reads();
else if (command === "fanout") await fanout(Number(argument ?? 100));
else console.log("usage: measure.mjs reads | fanout [sockets]");
