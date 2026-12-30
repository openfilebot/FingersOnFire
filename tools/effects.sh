#!/bin/bash
# effects.sh age-in-seconds sheet.png name...: draws each effect on the neck and puts them on one sheet.
cd "$(dirname "$0")/.." || exit 1
AGE=$1; SHEET=$2; shift 2; W=$(mktemp -d); A=""; n=0
for e in "$@"; do A="$A $e $AGE $W/$e.html"; done
tools/gradle.sh -q tool -Prun="effect$A" 2>&1 | grep -E 'error|Exception|at neck'
C="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
for e in "$@"; do
  perl -e 'alarm 60; exec @ARGV' "$C" --headless=new --user-data-dir="$W/p" --no-first-run --disable-background-networking --disable-component-update --disable-sync --disable-extensions "--host-resolver-rules=MAP * ~NOTFOUND" --hide-scrollbars --window-size=960,540 --screenshot="$W/$e.png" "file://$W/$e.html" >/dev/null 2>&1
  ffmpeg -v error -y -i "$W/$e.png" -vf "crop=480:300:240:190,scale=400:-1" "$W/t-$(printf %02d $n).png"; n=$((n+1))
done
ffmpeg -v error -y -i "$W/t-%02d.png" -vf "tile=5x5:padding=4" -frames:v 1 "$SHEET"; rm -rf "$W"
