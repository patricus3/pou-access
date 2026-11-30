# Pou Access

Screen reader accessibility for **Pou** on Android, made for TalkBack and [BackTalk](https://github.com/patricus3/backtalk).

Pou Access is a small Android app. It downloads the official Pou from APKPure, checks that it carries the developer's own signature, adds the accessibility layer, signs it with a key made on your phone and installs it. No game files are shipped with it.

## Download

Get `pou-access.apk` from the [latest release](../../releases/latest), install it, open it and press **Install Pou with accessibility**.

If Pou from Google Play is installed, Android only lets the accessible version replace it after it is uninstalled, and **uninstalling deletes the Pou saved on the phone**. Log in to a Pou account first (in Pou: Menu, Account), then log in again after installing. This is only needed once: later updates install over the game and keep your progress.

Because the game is re-signed, Google sign-in and in-app purchases don't work in the accessible version.

## What it does

- **Rooms and menus.** Every button is readable and can be activated: room buttons, the fridge, shop, closet, settings, dialogs and menus. Feeding, washing and giving potions are done by double tapping the item, which drags it to Pou for you.
- **Status.** The status item reads food, health, fun, energy, coins and level. Pou says when it gets hungry, sick, dirty or sleepy.
- **Every mini-game** reads its instructions when it starts, and has its own accessible way to play:
  - **Action games** (Hill Drive, Water Hop, Sky Hop, Food Drop, Cloud Pass, Jet Pou, Cliff Jump, Cliff Dash, Pet Walk, Beach Volley) use BackTalk direct touch while a round runs, with sound cues: road slope and tip-over warnings, a chime on the side to tap, a tone toward the falling food, a pitch for where the gap is, and more.
  - **Grid games** (Sad Tap, Match Tap, Color Tap, Memory, Sudoku, Pou Sounds, Find Pou, Tic Tac Pou, Four Pous) are played by swiping through labelled cells.
  - **Drag games** (Color Match, Connect, Word Find, Connect 2, Food Swap): pick cells by double tapping, then a button performs the drag.
  - **Aiming games** (Pou Popper, Star Popper, Hoops, Goal, Pool) list the shots you can take.
  - **Tilt games** (Sky Jump, Free Fall, Tumble): tilt the phone, and a panned tone points the way.

BackTalk turns direct touch on and off by itself during touch games: the patched game declares `dev.nvgt.capability.DIRECT_TOUCH_REGIONS` and marks its play area with a `dev_nvgt_direct_touch_region` view. The pause button stays outside it, so you can always reach it.

Made for Pou 1.4.141. Other versions may lose some labels until the layer is updated.

## How it works

The game's own code is not changed. The patch adds:

- `classesN.dex` with the accessibility layer (`runtime/src/pouaccess`). It gives Pou's single drawing surface a tree of virtual views, reads the game's state each frame and plays its sounds with a small synthesizer.
- A `<provider>` in the manifest that starts it, and BackTalk's direct touch capability flag.
- The `dev_nvgt_direct_touch_region` id resource.

The patcher (`patcher/`) uses [ARSCLib](https://github.com/REAndroid/ARSCLib) to edit the manifest and resources, and Android's apksig to verify and sign.

## Building

Needs a JDK and the Android SDK (platform 36, build-tools with aapt2, d8, zipalign and apksigner). No Gradle.

```
python build.py            # everything
python build.py runtime    # build/pou-access.dex
python build.py app        # build/pou-access.apk, the phone app
python build.py patch Pou.apk   # patch an APK on the PC into build/patched/
```

The phone app is signed with `work/pou-access-app.jks`, created on the first build. Keep it private and back it up, or the app can no longer be updated on people's phones.

## Credits

By patricus. Pou belongs to its developer; this project only adds accessibility to your own copy.
