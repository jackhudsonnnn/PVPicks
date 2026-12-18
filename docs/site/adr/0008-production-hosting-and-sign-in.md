# ADR 0008: Production on one server, with Google sign-in

- Status: accepted. Google sign-in, the 30-day and 12-hour sessions and the
  draft Terms and Privacy pages are built ([Backend](/backend#google-sign-in));
  the production profile and stack are built and tested locally
  ([Production](/production)); the server, DNS, Google client and bucket are
  not yet.
- Date: 2026-12-17

## Context

Production must run for weeks, keep its data, cost little at friend-group
scale and be easy to operate. It should also be easy to hand to another
operator: standard parts, few vendor services, and accounts that can be
transferred. The app has 16 always-on scheduled jobs (sports polling, bet
locks, card-game timers, cleanups), a zero-sum points ledger that needs
multi-row transactions, and a fairness rule that keeps hidden picks and cards
on the server.

The alternatives considered:

- **Managed AWS services** (RDS, a managed container runtime) cost about
  $101/mo, eight times one server at today's scale.
- **Serverless** (Lambda, API Gateway, DynamoDB, AppSync, Cognito) would be a
  near-total rewrite. The always-on jobs would cost money even with no
  players, the ledger needs the relational transactions DynamoDB lacks, and
  realtime visibility checks would move out of the server.
- **Amazon Cognito** for sign-in is free at this scale (10,000 monthly users),
  but it adds a second token layer in front of the existing sessions, more
  AWS settings to maintain, and ties every user's identity to one AWS account.

## Decision

- **Hosting:** one Amazon Lightsail 2 GB server in the AWS project's Region
  running the existing Compose stack (Caddy, backend, PostgreSQL), about
  $12.50/mo with snapshots. The load test on 2 CPUs served 200 players at a
  p95 of 267 ms ([Performance](/performance)). The static client may later
  move to S3 and CloudFront, which costs pennies.
- **Sign-in:** the backend signs players in with Google directly (Spring
  Security's OAuth 2 client) and links each account to its stable Google
  subject id. After that, the existing session cookies and
  sign-out apply unchanged. The first Google sign-in creates the account and
  asks for a username, so anyone can join; table invite links bring friends
  in. (The LAN mode, its sign-in codes and admin passwords were removed
  afterwards, 2026-12-17: Google is the only sign-in.)
  The app stores only the Google subject id and email; email is never shown to
  other players. The first sign-in also asks the player to confirm they're 18
  or older and agree to the Terms and Privacy Policy, and stores the date.
- **Admins** sign in with Google as well. The admin role goes to Google
  accounts allowlisted in server config, so production has no passwords.
- **Sessions:** 30 days, sliding: a used session renews, and an idle device is
  signed out after 30 days. Freezing or deleting an account still ends every
  session.

## Consequences

- Public Terms and Privacy Policy pages are required before launch (Google's
  consent screen links them).
- Losing an admin's Google account means editing the allowlist on the server.
- One server to back up, update and watch: nightly backups with a restore
  drill, log rotation and a JVM memory cap are part of the production setup.
- No high availability: a server failure means restoring from a snapshot or
  backup. That's acceptable before traction.
- Moving to another host is a Compose stack and a database dump. The Google
  OAuth client, domain and provider keys must be in transferable accounts.
- Scaling past one server needs the multi-instance work tracked in the
  working list (audience lookups per instance); ADR 0002's events already
  reach every instance.
