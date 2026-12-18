# The front door (docs: Production): Caddy, with the client built in as static files, its Caddyfile, and a
# Content-Security-Policy made for this build. The build renders one shell page (_shell.html) and the browser renders
# every route; there's no Node server at runtime. Built with the Caddyfile as a second context named "caddy"
# (infra/compose/docker-compose.prod.yml sets it; by hand: --build-context caddy=infra/caddy).
FROM node:22.12-slim AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build && node scripts/csp-header.mjs .output/public/_shell.html > /app/csp.caddy

FROM caddy:2.10.2-alpine
COPY --from=caddy Caddyfile /etc/caddy/Caddyfile
COPY --from=build /app/csp.caddy /etc/caddy/csp.caddy
# _headers is a Cloudflare file the build writes; the Caddyfile sets the cache headers instead.
COPY --from=build /app/.output/public /srv
RUN rm -f /srv/_headers
