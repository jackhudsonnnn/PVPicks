---
name: lan-party
description: Runbook for hosting a P2Picks LAN watch party on the owner's Mac (lan.p2picks.com) — pre-party checks, certificate renewal, Cloudflare A record, starting the stack, creating players, troubleshooting, and after-party dump and wipe. Use when the owner mentions a party, LAN, lan.p2picks.com, the certificate, or guests not connecting.
---

# LAN watch party runbook

The stack runs on the owner's Mac and serves `https://lan.p2picks.com` to
phones on the same Wi-Fi. Design and troubleshooting: `docs/site/lan.md`. Run
everything from the repo root. Shorthand used below:

```sh
LAN="docker compose -f infra/compose/docker-compose.lan.yml --env-file infra/compose/.env.lan"
```

Steps marked **(owner)** happen in a browser or on a router. Walk the owner
through them; don't try to do them yourself.

## Before the party (any time that day)

1. Check the certificate's expiry. It lasts 90 days:
   `openssl x509 -enddate -noout -in infra/caddy/certs/fullchain.pem`.
   If it has less than 7 days left, renew it:
   ```sh
   docker run --rm -v "$HOME/.p2picks-letsencrypt:/etc/letsencrypt" -v "$HOME/.secrets/cloudflare.ini:/cloudflare.ini:ro" certbot/dns-cloudflare:v3.0.1 renew
   cp -L ~/.p2picks-letsencrypt/live/lan.p2picks.com/{fullchain,privkey}.pem infra/caddy/certs/
   ```
2. Check that `infra/compose/.env.lan` has `PVPICKS_LAN_HOST=lan.p2picks.com`,
   the bootstrap admin and the BallDontLie key. Check that each one is set,
   never print the values.
3. Confirm the branch the owner wants to run is checked out, and that the
   backend tests pass on it.

## At the location

1. **(owner)** Join the Wi-Fi. Then get the Mac's address: `ipconfig getifaddr en0`.
2. **(owner)** In Cloudflare → p2picks.com → DNS, set the `lan` A record to
   that address with the proxy **off** (grey cloud). Then reserve the address
   for the Mac in the router.
3. Start: `$LAN up -d --build --wait`, then `$LAN ps` to check that it's healthy.
4. **(owner)** Sign in at `https://lan.p2picks.com/admin`. Create the owner's
   own player **first** (the first player hosts the party table), then
   everyone else in Users, or with `scripts/lan-players.sh`.
5. **(owner)** Open the site on one phone. If the name doesn't resolve, the
   router blocks public names that point at local addresses: add a local DNS
   entry for `lan.p2picks.com` on the router.

During the night: `caffeinate -dims` in a spare terminal, keep the Mac plugged
in, and watch the admin's Perf tab. Treat party data as real. Don't wipe or
restart the database without asking.

## Troubleshooting

- Backend logs: `$LAN logs -f backend`. Caddy/TLS: `$LAN logs caddy`.
- Players locked out by wrong codes: the admin unlocks them per player (card
  chip) or clears all of them from Perf.
- After a cert change: `$LAN restart caddy`.

## After the party

1. Ask whether to keep the night. If yes:
   `$LAN exec -T postgres pg_dump -U p2picks p2picks > recordings/lan/$(date +%F)-lan-party.sql`
2. Wipe, with the owner's OK: `$LAN down -v`.
3. Note bugs or wishes from the night in the conversation, for follow-up.
