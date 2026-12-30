#!/bin/zsh
# film.sh name seconds-before frames steps: draws many frames of the running game in a row and counts large flashes in them. See filmTool in WholeTest.kt.
cd "${0:a:h}/.."; mkdir -p build/shots; P=$(mktemp -d); F=$PWD/build/shots/film-$1
tools/gradle.sh tool -Prun="film $F.html $2 $3 $4" 2>&1 | grep -E 'rror:|Exception' | cut -c1-300
"${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}" --headless=new --user-data-dir=$P --no-first-run --disable-background-networking "--host-resolver-rules=MAP * ~NOTFOUND" --window-size=640,360 --virtual-time-budget=60000 --dump-dom "file://$F.html" 2>/dev/null | sed 's/<[^>]*>//g' > $F.txt
rm -rf $P $F.html; grep -m1 FAILED $F.txt | cut -c1-300; echo -n "$1: "; python3 tools/flashes.py $F.txt 30
