# Third-party material

Copied or converted in December 2026 from Notepad++ 8.9.9.1, https://notepad-plus-plus.org/
(source code: https://github.com/notepad-plus-plus/notepad-plus-plus, commit 066c93a)

- `app/src/main/res/drawable/npp_*.xml`: vectors redrawn after PowerEditor/src/icons/standard (toolbar and tabbar).
  The icon sets `line_*.xml` and `soft_*.xml` are drawn for Curlypad and are not from Notepad++.
- `app/src/main/res/raw/npp_menu.txt`: menu structure from PowerEditor/src/Notepad_plus.rc.
- `app/src/main/resources/syntax/*.txt`: languages, extensions, keywords and colors from langs.model.xml and stylers.model.xml.
- `app/src/main/assets/themes`: color themes from PowerEditor/installer/themes, unchanged. Their authors and licenses are listed below.
- `app/src/main/assets/autocomplete`: dictionaries from PowerEditor/installer/APIs, content unchanged. Some name their authors inside.
- `app/src/main/assets/udl`: Markdown language, copyright (c) Edditoria, MIT License, full text below, https://github.com/Edditoria/markdown-plus-plus
- Colors, toolbar order and status bar widths: stylers.model.xml, Notepad_plus.cpp, TabBar.cpp.

Copyright (C) 2021 Don HO <don.h@free.fr>. GNU General Public License, version 3, with the clarifications in the
Notepad++ LICENSE file: https://github.com/notepad-plus-plus/notepad-plus-plus/blob/master/LICENSE

Curlypad has its own name and logo (`app/src/main/res/drawable/dx_launcher*.xml`). The Notepad++ logo is not used.
Curlypad is an independent app by Jiří Dlabal, inspired by Notepad++.
It is not affiliated with or endorsed by Notepad++ or Don Ho. The name Notepad++ only tells what inspired it
and where the files above come from.

## Color themes

The themes are from Notepad++ 8.9.9.1 and their files are unchanged. These are their authors and licenses as the files state them.

- Bespin: Copyright (c) 2009 Oren Farhi, Orizen Designs, https://www.orizens.com. MIT License.
- Black board, Choco, Mono Industrial, Monokai, Plastic Code Wrap: Copyright (c) 2008 Fabio Zendhi Nagao, http://zend.lojcomm.com.br/. MIT License.
- Twilight: Copyright (c) 2008 Fabio Zendhi Nagao, 2011-2014 Renato Silva. MIT License.
- HotFudgeSundae, khaki, MossyLawn, Navajo, Solarized, Solarized-light: Paul Neubauer. Creative Commons Attribution 3.0 Unported, https://creativecommons.org/licenses/by/3.0/. Navajo is based on navajo.vim by R. Edward Ralston, khaki on khaki.vim by Frank Baruch, both Solarized themes on Solarized by Ethan Schoonover.
- Zenburn: Jani Kesänen, inspired by Zenburn for Vim by Jani Nurminen. GPL2. DarkModeDefault is based on it. GPL2.
- Deep Black: Mariusz Kasperkiewicz, based on Port VibrantInk by tyler. GNU Free License.
- Vibrant Ink: tyler, based on the TextMate theme by Justin Palmer. GNU Free License.
- Ruby Blue: tomsolo, based on the TextMate theme by John W. Long. GNU Free License.
- Obsidian: Joni Eskelinen. Pink (in Notepad++ under the name Hello Kitty), vim Dark Blue and the default colors (stylers.model) name no license of their own. The license of Notepad++ applies.

## Markdown language

MIT License, the text also applies to the themes marked with it above

Copyright (c) 2012 - present Edditoria

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Plugins

The app itself contains none of the languages it can run. Plugins for Python, PHP, SQL, JavaScript, TypeScript, Lua and
Ruby are separate packages with their own licenses. Each package holds the texts of its licenses in the folder licenses
and names the place of its source code in plugin.json.

## Libraries inside the app

AndroidX, Jetpack Compose, Kotlin and Kotlin coroutines. Copyright The Android Open Source Project, Google LLC,
JetBrains s.r.o. and contributors. Apache License, Version 2.0, http://www.apache.org/licenses/LICENSE-2.0

The app shows all these texts in Help > About > Legal, they are in `app/src/main/assets/legal`.
