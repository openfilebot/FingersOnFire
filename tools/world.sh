#!/bin/zsh
# world.sh name width height steps: a picture of the running game after some steps. See worldTool in WholeTest.kt.
cd "${0:a:h}/.."; mkdir -p build/shots
tools/gradle.sh tool -Prun="world $2 $3 $PWD/build/shots/$1.html $4" 2>&1 | grep -E 'on the screen|rror:|Exception|at fingersonfire' | cut -c1-400
tools/shot.sh $PWD/build/shots/$1.html $PWD/build/shots/$1.png $2 $3
