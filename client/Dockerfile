# The front door: Caddy, with the client built in as static files. The build
# renders one shell page (_shell.html) and the browser renders every route; there's no Node server at runtime.
FROM node:22.12-slim AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM caddy:2.10.2-alpine
# _headers is a Cloudflare file the build writes; the Caddyfile sets the cache headers instead.
COPY --from=build /app/.output/public /srv
RUN rm -f /srv/_headers
