#!/usr/bin/env bash
# PostToolUse hook: format and lint-fix a client file Claude just edited.
# Exit 2 sends remaining (unfixable) ESLint errors back to Claude so it fixes them.
set -uo pipefail

file=$(jq -r '.tool_response.filePath // .tool_input.file_path // empty')
root="${CLAUDE_PROJECT_DIR:-$(pwd)}"
client="$root/client"

case "$file" in
  "$client"/src/routeTree.gen.ts) exit 0 ;;
  "$client"/*.ts|"$client"/*.tsx|"$client"/*.js|"$client"/*.jsx) lint=1 ;;
  "$client"/*.css|"$client"/*.json|"$client"/*.md) lint=0 ;;
  *) exit 0 ;;
esac
[ -f "$file" ] || exit 0
cd "$client" || exit 0

npx --no-install prettier --write --log-level warn "$file" >/dev/null || true

if [ "$lint" = 1 ]; then
  if ! out=$(npx --no-install eslint --fix --quiet "$file" 2>&1); then
    printf 'ESLint errors remain in %s:\n%s\n' "$file" "$out" >&2
    exit 2
  fi
fi
exit 0
