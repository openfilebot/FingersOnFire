# FingersOnFire sound effects

Dry mono pick-like dyads in E, short enough not to mask the next action. Use the existing stereo output and Song gain, not the visual Effects slider. No hover, slider, fret or per-note chatter. Never cue during play, jam, cable setup or tuning. Keep the existing Chimes (stars, fall, countdown, record and score entry), tuner, calibration clicks and synthesized guides unchanged.

| Priority | Event | Design and Android asset | State |
| --- | --- | --- | --- |
| P1 | Home opens Settings, Gear, Account, Song or Arcade; Settings opens reading | E4 to B4 pick, sfx/enter.pcm | Integrated, 5,305 samples, peak -6.4 dBFS |
| P1 | Return from those menus to Home or reading to Settings | B4 to E4 damped reply, sfx/back.pcm | Integrated, 5,153 samples, peak -6.6 dBFS |
| P2 | Game.open rejects a card, finds no playable parts, or receives an active Desk.away failure | E3 muted double knock, sfx/refused.pcm | Integrated, 6,517 samples, peak -7.5 dBFS |

Verify each path with synthetic input, silence on redraw and mute, output timing, asset format, and offline Gradle checks. Listening and Android runtime checks require separate evidence.

## Reproduction and checks

Run the sound-effects skill's `python3 scripts/sfx.py render tools/sfx/menu.json --output listen` with the absolute script path and a fresh output directory. Copy listen/audition.html to tools/sfx/audition.html for local comparison. For each cue use `ffmpeg -i listen/master/NAME_01.wav -f s16le app/src/main/assets/sfx/NAME.pcm` in a clean tree. Only the mono 48 kHz PCM16 exports ship. The first render had six variants, -25 LUFS target and no flags.

MainActivity loads assets during game creation. Game.frame compares the settled screen to its previous state; MenuVoice replaces the prior stroke and mixes into Game.render without changing the frame count. Song gain is capped at unity before 0.65 attenuation. Away, mute and listening screens clear the voice.

2026-12-31: final render has nine variants, zero flags and unchanged navigation masters. Refusal is an event, not a poll of the message. Cancelled jobs never enter the failure callback. A changed screen, replaced shelf or lost focus suppresses stale results.

Offline Gradle check in the fresh /root/sfx1056/snapshot copy passed: 247 tests, zero failures, Android stubs compiled. Optional recorded trace absent and skipped. Both focused synthetic menu tests passed separately: Settings entry, redraw, Back, focus loss, zero gain, repeat failures, initial refresh and cancellation. Tests ignore Player's 1e-6 keep-awake pulse. Other navigation branches and empty-part rejection were reviewed in code, not individually exercised by the focused tests.

Android aapt packaged the assets directory and extracted files matched byte for byte. All three PCM hashes matched the Windows checkout (33,950 bytes total); no masters or audition page in the asset archive. No full SDK in the container: installable APK, physical device playback, and subjective listening not verified.
