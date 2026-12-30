#!/bin/zsh
# flashes-all.sh [play|arcade] [song]: measures large flashes on drawn frames through a whole song, ten seconds at a time. Shows each stretch and the most of all.
cd "${0:a:h}/.."; m=${1:-arcade}; s=${2:-song_night-drive}; go="$s,arcade,0.5,level_Expert,start"; [[ $m == play ]] && go="$s,play"; n=(${=3:-1 11 21 31 41 51 61 71 81 91 101 111})
for t in $n; do tools/film.sh all$m$t $t 300 $go,played,0.1; done 2>&1 | tee /tmp/flashes.$$ | sed 's/ large flashes in any second//;s/ from the bottom left//;s/largest part of an area flashing together //;s/; mean.*//'
echo "most in any second: $(sed -n 's/.*at most \([0-9]*\) large.*/\1/p' /tmp/flashes.$$ | sort -n | tail -1)"; rm /tmp/flashes.$$
