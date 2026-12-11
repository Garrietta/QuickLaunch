<div align="center">

# ⚡ Quick Launch — Finder edition

**One search bar for apps, the web, notifications and actions. Apps always come first.**

A fork of [AhmedTheGeek/QuickLaunch](https://github.com/AhmedTheGeek/QuickLaunch) that turns the
Spotlight-style app launcher into a phone-wide search, built to replace Samsung's Finder.

[**Download the latest APK**](../../releases/latest/download/QuickLaunch.apk) · [How it works](docs/TECHNICAL.md) · GPL-3.0

</div>

---

## What it does

Type **youtube** and you get, in order:

1. **YouTube**, the app (the top hit, launched with Enter)
2. its **newest notification**, or a **suggested action** ("Search YouTube…")
3. **youtube.com**, opened in your default browser (not hijacked by the app)

then other apps, actions, contacts, settings pages, matching notifications, and the web: a
"Search Google" row, your **past searches**, **websites** and **live suggestions** that update as you type.
Tap the ↖ arrow on a suggestion to put it in the search box and keep typing.

### Actions

Type an action, pick it, and fill in its steps right in the bar (a chip shows where you are; Backspace on
an empty box goes back a step, the chip's × cancels):

| Type | What happens |
|---|---|
| `message` → contact → text | Google Messages opens on that conversation with your text typed in, one tap from sent (RCS works). Optional: send instantly as SMS. |
| `text mom running late` | The same, in one line. |
| `call sam` | Calls (or opens the dialer, if you don't grant call permission). |
| `email jo` → subject → message | Opens a drafted email. |
| `event lunch with Sam tomorrow 1pm for 90 min` | Calendar's new-event screen, filled in. |
| `timer 10 min`, `alarm 6:30am` | Sets it in the Clock app without opening it. |
| `note buy milk` | Saves to Google Keep (or Samsung Notes). |
| `directions to costco` | Starts navigation in Google Maps. |
| `youtube lofi`, `play store termux`, `maps pizza` | Searches inside that app. |
| `12*7`, `200 * 15%` | Inline result; Enter copies it. |
| `wifi`, `battery`, `developer options` | Opens that settings page. |

### AI assistants

Type an assistant's name and your prompt: **`claude what's on my calendar today`**, `chatgpt …`,
`gemini …`, or **`ask`** to pick one. Typing just `claude` offers **Ask Claude…** under the app. Enter hands
the prompt to the app (shared text, or Claude Code's `claude://code/new?q=` link for **Claude Code**).

**Send right away:** turn on *Quick Launch auto-send* (Settings › Send automatically). Android gives no
app a way to press Send in another app's chat, so this small accessibility service does it: it stays idle
until Quick Launch hands your text to an app, then watches only that app for up to 12 seconds and taps
Send only if the message box holds exactly what you typed. It works the same for Google Messages, so
`text mom running late` is sent as RCS without another tap.

Your own agents count too: any app named **Muse** or **Droid** is treated as an assistant (change the
names, or add any app that accepts shared text, in Settings). Prompts and messages are never sent to the
search engine for suggestions.

## Make it your phone's search (Galaxy Z Fold 8 / One UI 9)

One UI's Finder bar is built into the Home screen and can't be pointed at another app, so:

1. **Home screen bar:** pinch the Home screen › Settings › *Show search on Home screen* › turn Finder off.
   Then open Quick Launch's settings › *Search bar widget* › Add, and drop it above the dock where Finder was.
2. **Side key and corner swipe:** Settings › Apps › Default apps › *Digital assistant app* › Quick Launch.
   Holding the side button (set to Digital assistant) or swiping up from a bottom corner now opens it.
3. **Your own gestures:** point any gesture app (or Good Lock's One Hand Operation+) at Quick Launch, or
   at a link:
   - `quicklaunch://search?q=weather` opens with text
   - `quicklaunch://ask?to=claude&q=summarize%20this` starts a prompt
4. **Quick Settings tile**, **Share › Search with Quick Launch**, and **Quick Launch** in the text
   selection menu all open it too.

## Look

On Galaxy phones the search card is **glass the way One UI 9 Home draws widgets**: a solid shape tinted
from your wallpaper's palette over a blur of the screen behind it, blurred but still recognizable
(Samsung's own blur through SemBlurInfo; Android's standard window blur does nothing on One UI). ⚙ › Look
sets the glass (Clear, Balanced, Strong, or Frosted for One UI's dialog material) and the blur of the screen
around it, light or dark to match the system. "Reduce transparency and blur" and Galaxy Themes turn it
off, as they do for One UI itself.

The Home screen search bar is built like the widgets One UI 9 Home turns into glass: one solid
rounded shape in your wallpaper's colors behind the content, so Home adds its own blur and translucency.

## Install

1. Download [QuickLaunch.apk](../../releases/latest/download/QuickLaunch.apk) on the phone and install it.
   Each push to `main` builds a new one, and it installs over the previous build.
2. Open it and tap ⚙ for setup: *Display over other apps* (instant mode), *Notification access*,
   *Contacts*, and the steps above.
3. Sideloaded apps on Android 13+ need **App info › ⋮ › Allow restricted settings** before notification
   access (and the Ctrl+Space accessibility shortcut) can be switched on.

It installs as `com.garrietta.quicklaunch`, so it sits next to the original if you have it.

## Privacy

- Turn on *Search in the Google app* to send web searches to the Google app instead of the browser: it's
  signed in to your account, so results and its suggestions are personalized (Quick Launch's live
  suggestions can't be, since it has no access to your Google account).
- What you type goes to your search engine only for **live suggestions** (switch it off in Settings), and
  never when it's a message, an AI prompt or another action.
- Site icons come from Google's favicon service. Nothing else uses the network.
- Search history, notifications and contacts stay on the phone. No analytics.

## Everything from the original

Keyboard-first (Ctrl+Space, ↑ ↓, Enter, Ctrl+1–9, Ctrl+D to pin), instant overlay, frecency ranking,
pins, most-used apps, clipboard links, long-press menus, drag to split screen, big-screen layout.
See [docs/TECHNICAL.md](docs/TECHNICAL.md).

## Building

`./gradlew :app:testDebugUnitTest :app:assembleRelease`. GitHub Actions does this on every push and
publishes the APK as the `latest` release. Builds are signed with one key kept in the Actions cache; to pin
it for good, add repository secrets `SIGNING_KEYSTORE_B64` (base64 of a .jks with alias `quicklaunch`) and
`SIGNING_KEYSTORE_PASSWORD`.

## License

GPL-3.0. See [LICENSE](LICENSE).
