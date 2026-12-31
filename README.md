# FingersOnFire

A guitar game for wide Android screens, made for playing real songs on a real guitar. The neck is a road towards
you: frets across, strings one above the other, notes and chord shapes coming from the horizon to the fretboard at
your edge. Plug in a Real Tone Cable and play.

![Arcade, in the middle of a song](docs/arcade.png)

- **Arcade**: pick a song and one of four levels, keep the energy up, earn stars, put three letters on the table.

- **Practice** finds out *why* you miss, gives you one thing to do about it, raises the speed as you get it
  right, and brings a piece back when you are about to forget it.
- **Exploration** takes a song apart: every note explained, other places to play a phrase, the chord of the
  moment and what fits over it. Or play freely and see what you are playing.
- **In tune**: with the cable in, before the first song, arcade run or jam after opening the app, every open string is played in turn, low first, and the
    next comes only when this one is in tune. The same screen leads you to any other tuning or capo a song wants, or
    the song can be moved to fit your guitar.
- **Yours**: songs, stages, characters, guitars and note shapes come from what your account owns. Any glTF 2.0
  model can be one. Use the hearts on song cards to save favorites and sort by plays or title.
- **Without a connection**: [foc-cache](https://central.sonatype.com/artifact/io.github.haven-hvn/foc-cache) retrieves
  published content. After authenticated unlock, a song is saved as a decrypted Feedpak in private, non-backup
  storage under `songs/<wallet>/<pieceCID>.feedpak`. Once the file is committed, the encrypted download is released.
  Clear songs use the original cache file. Covers are read from the package, not saved separately. Disconnecting
  removes that wallet's decrypted songs. Favorites, play counts and progress follow the Arkiv record key.

One song, Night Drive, comes with the game and needs no account.

## Where things are

| | |
|---|---|
| `core/` | The whole game in plain Kotlin, with no Android in it. Built and tested on any computer |
| `app/` | The thin Android layer, a build of its own |
| `tools/` | Offline Gradle, tests, and pictures of the running game |
| `docs/` | The phases of the work, in order, then building and release |

```
./gradlew check                                    # the same, with the Gradle wrapper
tools/gradle.sh check                              # everything that can be checked without the Android SDK
tools/t.sh "game: "                                # tests by name
tools/world.sh name 1600 900 "played,song_night-drive,play,20"   # a picture of the running game
tools/film.sh name 20 90 played,song_night-drive,play            # counts flashes on drawn frames
tools/flashes-all.sh arcade song_night-drive                     # the same through a whole song
```

[RELEASING.md](RELEASING.md) says how to cut a release: signed `v1.0.N-<sha>` tag, then the GitHub release the `android` workflow fills with universal, arm64-v8a and x86_64 APKs.
