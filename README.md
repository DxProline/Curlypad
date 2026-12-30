<p align="center"><img src="docs/logo.svg" width="112" height="112" alt="Curlypad logo"></p>

<h1 align="center">Curlypad</h1>

<p align="center">A text and code editor for Android, for people who want more than a notepad.</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-2.0.0-5A3FE0" alt="Version 2.0.0">
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84" alt="Android 8.0 or newer">
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF" alt="Kotlin and Jetpack Compose">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0--or--later-blue" alt="License GPL-3.0-or-later"></a>
</p>

<p align="center">
  <img src="docs/screenshots/python.png" width="19%" alt="A Python file in the classic light look">
  <img src="docs/screenshots/run-code.png" width="19%" alt="The output of a Python script under its code">
  <img src="docs/screenshots/dark-look.png" width="19%" alt="A TypeScript file in a dark look">
  <img src="docs/screenshots/ocean-look.png" width="19%" alt="An HTML file in the Ocean look">
  <img src="docs/screenshots/appearance.png" width="19%" alt="The Appearance window with looks, icons and colors">
</p>

## What it does

- **Edits real code.** Syntax colors, folding, bracket matching, automatic indentation, word completion and your own languages.
- **Keeps your work.** Open tabs and unsaved texts survive the end of the app. Backups bring back overwritten and closed texts.
- **Respects your files.** UTF-8, UTF-16 and ANSI, Windows, Unix and Mac line endings. Saving keeps what the file had.
- **Finds everything.** Find, Replace and Mark with regular expressions, in one file, in all open tabs or in a whole folder.
- **Works in bulk.** Column selection, several carets, macros, sorting, joining and cleaning of lines.
- **Shows more at once.** Two views, a folder as a workspace, a function list and a document map.
- **Looks the way you like.** Seven looks, light and dark mode, three icon sets, color themes, your own accent and background.
- **Runs code on the phone.** Optional plugins run your scripts without the internet.

No advertisements and no analytics. The internet is used only to download the plugins you choose, and for
[WakaTime](https://wakatime.com) if you turn it on with your own key. See the [privacy policy](https://dxproline.github.io/Curlypad/privacy.html).

## Plugins

The app stays small because it contains no language runtimes. Each one is a separate package with its own license.

| Plugin | Runs | License |
|---|---|---|
| Python 3.14 | Python scripts, standard library | MPL-2.0 |
| SQL (SQLite 3.55) | SQLite queries | Apache-2.0 |
| JavaScript and TypeScript | `.js` and `.ts` files | MIT |
| Lua 5.4 | Lua scripts | MIT |
| Ruby 3.4 | Ruby scripts | MIT |

1. Download a package from [Releases](https://github.com/DxProline/Curlypad/releases) and leave it zipped.
2. In Curlypad open **Plugins > Plugins... > Install from file...** and choose it.
3. Open a script and choose **Plugins > Run Code**.

The app installs only packages whose size and SHA-256 match the values built into it. A plugin has no access to the
internet, to your files or to other apps. The code of the plugins is in [`plugins/`](plugins). A runner for PHP is in the
source too, but its package is not published.

## Build it yourself

You need JDK 17 or newer (the one inside Android Studio works), Android SDK 37 and build tools 36.0.0.

```
git clone https://github.com/DxProline/Curlypad.git
cd Curlypad
./gradlew testDebugUnitTest assembleDebug
```

On Windows use `gradlew.bat`. The APK is then in `app/build/outputs/apk/debug`. It runs on Android 8.0 (API 26) and newer.

| Folder | Content |
|---|---|
| `app/src/main` | The app, written in Kotlin with Jetpack Compose |
| `app/src/test` | Unit tests |
| `app/src/androidTest` | Tests that run on a phone or an emulator |
| `plugins` | Workers of the plugins, their licenses and the script that builds the packages |
| `docs` | Logo, screenshots and the privacy policy |

## Feedback

Found a bug or have an idea? Open an [issue](https://github.com/DxProline/Curlypad/issues).

## About

Curlypad is created by Jiří Dlabal, a college student and developer whose passion for Notepad++ led to building a similar
editor for phones.

It is an independent project inspired by [Notepad++](https://notepad-plus-plus.org/) by Don Ho, a separate program for
Windows. Curlypad is not affiliated with or endorsed by Notepad++ or Don Ho.

## License

[GPL-3.0-or-later](LICENSE). Toolbar icons, color themes and dictionaries come from Notepad++ (GPL).
Everything taken from other projects is listed in [NOTICE.md](NOTICE.md).
