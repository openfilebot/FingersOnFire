#!/bin/sh
# shot.sh page.html picture.png width height: opens a recorded frame in headless Chrome with no network.
set -e
P=$(mktemp -d)
C="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
run() { perl -e 'alarm 90; exec @ARGV' "$C" --headless=new --user-data-dir="$P" --no-first-run --no-default-browser-check --disable-background-networking --disable-component-update --disable-sync --disable-extensions "--host-resolver-rules=MAP * ~NOTFOUND" --hide-scrollbars --window-size="$3,$4" "$5" "file://$1" 2>/dev/null; }
run "$1" "$2" "$3" "$4" "--screenshot=$2" > /dev/null
run "$1" "$2" "$3" "$4" --dump-dom | grep -o '<pre id="errors.*' | sed 's/<[^>]*>//g' | head -20 || true
rm -rf "$P"
