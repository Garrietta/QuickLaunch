<div align="center">

# ⚡ Quick Launch — Finder edition

**One search box for apps, the web, notifications, people, actions and your AI assistants. Apps come first.**

A fork of [AhmedTheGeek/QuickLaunch](https://github.com/AhmedTheGeek/QuickLaunch) that turns the
Spotlight-style app launcher into a phone-wide search, built to replace Samsung's Finder.

[**Download the latest APK**](../../releases/latest/download/QuickLaunch.apk) · [How it works](docs/TECHNICAL.md) · GPL-3.0

</div>

---

## What it does

**Before you type:** your pinned apps and the ones you use most, favoring those you open around this time
of day; one-tap actions, your recent searches and what's trending. If you just copied a link, that comes first.

**Type `youtube`** and you get, in order:

1. **YouTube**, the app, with what you can do in it: *Search YouTube*, and its own shortcuts
2. its **newest notification**, with a reply button when it's a message
3. **youtube.com**, in your default browser
4. other apps that match, then everything else

**Type anything else** and Enter searches the web. Under it are your assistants (**Ask** Claude, ChatGPT,
Gemini …), then your past searches, websites and live suggestions, with names and pictures for people,
films and places. ↖ puts a suggestion in the box so you can keep typing.

It forgives a typo (`calender` opens Calendar), and learns: what you pick a couple of times for the same
letters goes first.

**Put the keyboard away** (its hide button, or just pull at the results) and the box grows down to the bottom of
the screen with more of everything: more apps, people and settings, other apps to search in, further searches.

### Answers

`12*7`, `200 * 15%`, `5 miles in km`, `how many ml in a cup`, `72f`, `100 usd to eur`, `£50`,
`time in tokyo`. Enter copies the result.

### Actions

Type an action, pick it, and fill in its steps. Backspace on an empty box goes back a step; the chip
above the box cancels.

| Type | What happens |
|---|---|
| `text mom running late` | Google Messages opens on that chat with your text in it, or sends it for you |
| `message` → person → text | The same, step by step |
| `call sam`, `email jo` | Calls, or opens a drafted email |
| `event lunch with Sam tomorrow 1pm for 90 min` | Calendar's new-event screen, filled in |
| `timer 10 min`, `alarm 6:30am` | Set without opening the Clock app |
| `note buy milk` | Saves to Google Keep or Samsung Notes |
| `directions to costco` | Starts navigation in Google Maps |
| `youtube lofi`, `play store termux` | Searches inside that app |
| `flashlight`, `pause`, `next song`, `volume 40` | Does it on the spot |
| `wifi`, `battery`, `developer options` | Opens that settings page |

**Long-press** anything for more: an app's own shortcuts, pin, uninstall; reply to or act on a
notification; copy or edit a search. Long-press an app and keep dragging to open it in split screen.

### AI assistants

- **`claude what's on this week`** hands the prompt to that app. `ask` lists all of them, and any search
  can go to one with a tap on its chip.
- **Send right away:** turn on *Send prompts right away* in settings. Android lets no app press Send in
  another app's chat, so a small accessibility service does it. It sleeps until Quick Launch hands text to an
  app, watches only that app for a few seconds, and taps Send only if the box holds exactly what you typed.
- **Ask about your screen:** with Quick Launch as your digital assistant, opening it with the side
  button or corner swipe offers to send a picture of the screen to an assistant or to Google Lens. Android 17 wants
  that allowed first: the switch for screenshots is where you chose the assistant app.
- Apps named **Muse** or **Droid** count as assistants too. Change the names, or add any app that takes
  shared text, in settings.

## Make it your phone's search (Galaxy Z Fold 8 / One UI 9)

1. **Samsung's own Finder button or bar:** ⚙ › *Finder button on the Home screen* › Turn on. A tap on it then opens
   Quick Launch, whether it is the button next to Google's box or the wide bar, whose microphone then searches in Quick
   Launch as well. Hold it when you want Finder itself. One UI has no setting for this and starts no app that could be
   swapped, so a small accessibility service lays an invisible button over Samsung's
   ([how it works](docs/TECHNICAL.md#samsungs-finder-button)).
2. **Or a bar of its own:** pinch the Home screen › Settings › *Show search on Home screen* › turn Finder off.
   Then ⚙ › *Search bar on the Home screen* › Add, and drop it where Finder was.
3. **Side button and corner swipe:** ⚙ › *Side button and corner swipe* › choose Quick Launch as the digital
   assistant app. This also keeps it ready in memory, and lets it show apps' shortcuts and ask about your
   screen. If you chose it before version 2.1, pick *None* once and then Quick Launch again.
4. **Your own gestures:** point any gesture app (or Good Lock's One Hand Operation+) at Quick Launch, or
   at a link: `quicklaunch://search?q=weather`, `quicklaunch://ask?to=claude&q=summarize%20this`,
   `quicklaunch://action/timer`, `quicklaunch://settings`.
5. **Quick settings button**, **Share › Search with Quick Launch**, and **Quick Launch** in the text
   selection menu open it too.

## Look

On Galaxy phones the search box is **glass the way One UI 9 draws widgets**: a light blur of what's behind
it, and over that a solid shape in your wallpaper's color. ⚙ › Look has a live preview on your own wallpaper
with sliders for the blur, the color and how dark the screen behind gets, ready-made looks, and the choice of
leaving the rest of the screen clear or blurring it too. The box can also sit just above the keyboard.

It opens by dropping in the search box and unfolding the results under it, in 0.3 seconds; you can type from the
first frame. Android's own animation settings apply: turned off, it simply appears.

The Home screen bar asks One UI Home for that same glass. If the blur doesn't look right, ⚙ › Look › *Blur
details* shows what One UI reported, ready to copy.

## Install

1. Download [QuickLaunch.apk](../../releases/latest/download/QuickLaunch.apk) on the phone and open it.
   Every build installs over the previous one, and ⚙ tells you when there is a newer one.
2. Tap ⚙ and go through *Setup*.
3. If a switch is greyed out: **App info › ⋮ › Allow restricted settings**, then try again. Android
   does this to apps that don't come from a store.

It installs as `com.garrietta.quicklaunch`, so it sits next to the original if you have it.

## Privacy

- What you type goes to your search engine for **live suggestions** (you can switch that off). It never
  does when it's a message, an AI prompt or another action.
- It also goes online for site icons, trending searches, exchange rates and, from the settings screen, to
  look for updates. None of those requests say anything about you.
- Search history, what you usually pick, notifications and contacts stay on the phone. The picture of the
  screen is kept in memory only, until the panel closes or you send it somewhere. No analytics.

## Everything from the original

Keyboard-first (Ctrl+Space, arrows, Enter, Ctrl+1–9, Ctrl+D to pin), instant overlay, frecency ranking,
pins, most used apps, clipboard links, drag to split screen. See [docs/TECHNICAL.md](docs/TECHNICAL.md).

## Building

`./gradlew :app:testDebugUnitTest :app:assembleRelease`. GitHub Actions does this on every push and
publishes the APK as the `latest` release. Builds are signed with one key kept in the Actions cache; to pin
it for good, add repository secrets `SIGNING_KEYSTORE_B64` (base64 of a .jks with alias `quicklaunch`) and
`SIGNING_KEYSTORE_PASSWORD`.

The *UI check* workflow drives a debug build on emulators the size of a folded Fold 8, with Android 15 and 17: what it
shows for a list of queries, whether it opens without a jump, whether hand-offs, replies, the assistant and Samsung's
Finder button work (on a stand-in for One UI Home), and screenshots, all in the job logs.

## License

GPL-3.0. See [LICENSE](LICENSE). Icons are Google's Material icons (Apache 2.0). Exchange rates by
[Exchange Rate API](https://www.exchangerate-api.com).
