#!/bin/zsh
# Runs tests whose name holds any of the words given, one after another, and shows their results only.
cd "${0:a:h}/.."
out=$(tools/check.sh tests); [[ "$out" == *SUCCESSFUL* ]] || { print -r -- "$out"; exit 1 }
for w in "$@"; do tools/gradle.sh test -Ponly="$w" 2>&1 | grep -E '^(FAILED|        |[0-9]+ passed)|Exception' | grep -v 'finished with non-zero' | cut -c1-420; done
