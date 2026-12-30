#!/bin/zsh
# Compiles the core (its tests with "tests", the Android layer with "app") and shows only errors and warnings.
cd "${0:a:h}/.."
t=compileCore; [[ "$1" == tests ]] && t=compileCoreTest; [[ "$1" == app ]] && t=checkApp; out=$(tools/gradle.sh $t 2>&1)
print -r -- "$out" | grep -A1 -E 'error:|warning:' | cut -c1-240 | head -${2:-60}
print -r -- "$out" | grep -E '^BUILD'
