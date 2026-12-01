#!/bin/zsh
# Local preview that keeps itself up to date with GitHub (e.g. Pages CMS edits).
# Pulls every minute; the Astro dev server refreshes the page automatically.
#   npm run live      → open http://localhost:4321   (Ctrl+C to stop)
cd "${0:A:h}/.." || exit 1
export PATH="$HOME/.local/node/bin:$PATH"

npx astro dev --port 4321 &
DEV=$!
trap 'kill $DEV 2>/dev/null; npx astro dev stop >/dev/null 2>&1; exit 0' INT TERM EXIT

while true; do
  sleep 60
  before=$(git rev-parse HEAD)
  if git pull -q --ff-only 2>/dev/null; then
    [ "$(git rev-parse HEAD)" != "$before" ] && echo "[$(date +%H:%M)] pulled: $(git log --oneline -1)"
  else
    echo "[$(date +%H:%M)] couldn't pull (local changes not yet pushed?) – will retry"
  fi
done
