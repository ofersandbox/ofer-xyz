#!/bin/zsh
# Local preview that keeps itself up to date with GitHub (e.g. Pages CMS edits).
# Pulls every minute; the Astro dev server refreshes the page automatically.
#   npm run live      → open http://localhost:4321   (Ctrl+C to stop)
cd "${0:A:h}/.." || exit 1
export PATH="$HOME/.local/node/bin:$PATH"

STARTED_HERE=0
if curl -s -o /dev/null http://localhost:4321/; then
  echo "A preview is already running at http://localhost:4321 – this window will just keep it updated."
  echo "(Ctrl+C here stops the updates, not that preview.)"
else
  npx astro dev --port 4321 &
  DEV=$!
  STARTED_HERE=1
  echo "Preview starting at http://localhost:4321 – Ctrl+C to stop."
fi

cleanup() {
  if [ "$STARTED_HERE" = 1 ]; then
    kill $DEV 2>/dev/null
    npx astro dev stop >/dev/null 2>&1   # in case Astro moved itself to the background
  fi
  exit 0
}
trap cleanup INT TERM

while true; do
  sleep 60 & wait $!   # 'wait' lets Ctrl+C stop the script right away
  before=$(git rev-parse HEAD)
  if git pull -q --ff-only 2>/dev/null; then
    [ "$(git rev-parse HEAD)" != "$before" ] && echo "[$(date +%H:%M)] pulled: $(git log --oneline -1)"
  else
    echo "[$(date +%H:%M)] couldn't pull (local changes not yet pushed?) – will retry"
  fi
done
