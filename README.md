# Lume

[По-русски](README.ru.md)

I wanted a light, good-looking launcher for my own TV stick, with a screensaver that reacts to music. This is it.

![Ribbons of light moving with the music](docs/music.webp)

| | |
|---|---|
| ![Music](docs/music-1.jpg) | ![Music](docs/music-2.jpg) |
| ![Clock](docs/clock.jpg) | ![Apps only](docs/apps.jpg) |

## What it does

- **Home** with film and series posters and your apps, or with apps only.
- **Open in**: OK on a poster shows the installed apps that can open the title (Stremio, Nuvio, Lampa, Wholphin) or find its trailer (SmartTube, YouTube).
- **Search** for apps, films and series in one place.
- **Apps** in sections. Hold OK to pin, move or hide one.
- **Screensaver**: ribbons that follow the bass, melody and hats of whatever is playing. Without music, a clock.
- **Music by remote** on that screen: ◀ ▶ change the song, hold them to rewind or fast-forward, OK pauses, ▲ ▼ change the pattern.
- **Looks**: three styles; gradients, plain colours or your own photo behind them.
- English and Russian. No ads, no telemetry. The APK is about 350 KB.

Needs Android TV or Google TV, Android 8.0 or newer. I use it on a Mi TV Stick 4K (2nd gen).

## Install

Get the APK from [Releases](../../releases), turn on USB or wireless debugging on the TV, then:

```bash
adb install -r lume-2.0.0.apk
adb shell cmd package set-home-activity tv.lume.launcher/.HomeActivity
```

If the Home button still opens Google's launcher, turn on Settings → Home button in Lume. It is an accessibility
service that watches only for that button and that launcher, and can't read the screen.

To remove Lume: `adb uninstall tv.lume.launcher`.

## Screensaver

Turn it on in Settings → Screensaver. If your TV hides the system screen it needs:

```bash
adb shell "cmd notification allow_listener tv.lume.launcher/tv.lume.launcher.MusicAccess; pm grant tv.lume.launcher android.permission.RECORD_AUDIO; settings put secure screensaver_components tv.lume.launcher/.Screensaver"
```

Android shows what is playing only to apps with notification access, and lets them measure the TV's sound only with the
microphone permission. Lume doesn't read notifications or record anything. Both can be refused: you get just the clock,
or ribbons that move by themselves.

While music plays, a button with the song appears at the top of Home and opens the same screen at once.

## Network

Posters and search use Cinemeta (`strem.io`, `metahub.space`), or TMDB if you enter your own free key, for example for
Russian titles. With apps only, nothing is requested. A song's cover is downloaded if the player gives only a link to it.

## Good to know

- HDRezka is a plain tile: it doesn't accept a title from other apps.
- `resources.arsc ... uncompressed and aligned` during install means one of the TV's own overlays is badly packed. Build with
  `-Plume.targetSdk=29` to get around it.

## Build

JDK 17 and Android SDK 35:

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

For your own signing key, put `lume.storeFile`, `lume.storePassword`, `lume.keyAlias` and `lume.keyPassword` in
`local.properties`. Otherwise the debug key is used.

## Thanks

[Flix Launcher](https://github.com/HatriGt/flix-launcher) for the idea and the Home button approach (MIT),
[Nayuki](https://github.com/nayuki/QR-Code-generator) for QR codes (MIT), Adwaita Sans / Inter for the clock digits (OFL 1.1),
Cinemeta for titles and ratings. This product uses the TMDB API but is not endorsed or certified by TMDB.

Written with the help of Claude. MIT licence.
