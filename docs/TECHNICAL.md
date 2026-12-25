# Quick Launch — technical notes

How it works, why it is built the way it is, and how to build it. For the short version see the
[README](../README.md).

## What happens on a keystroke

Everything is in memory and on the main thread: `Ranker` scores the apps, `Composer` decides what to show
and in which order, `ResultsView` binds it to pooled views. Suggestions, contacts, notifications and shortcuts
arrive later and run the same path again. Three rules keep that calm: the card holds its height for a moment
after a keystroke, the list never moves while a finger is on it, and the scroll position stays put.

- **Ranking apps:** exact > prefix > word prefix > initials (`mbs` → Meta Business Suite, `yt` → YouTube) >
  middle of a word > one typo > scattered letters, with a boost for apps you open often (7-day half-life) and
  for pins. A trailing space marks a complete word (`my ` finds My Tello, not MyDyson). One typo away from an
  app's whole name counts as that name when nothing matches better.
- **Learned picks** (`PickStore`): what was chosen for exactly these letters, decaying over a month. After two
  recent choices it goes first, app or not. Choosing something else counts against it.
- **One clear app** gets the full treatment: its actions and shortcuts as chips, its latest notification, its
  website. While several still fit ("m"), they share a line of icons.
- **Before you type:** pins, then apps by device-wide usage over the last 14 days (needs *Usage access*)
  blended with your Quick Launch history and with which hours of the day each app gets opened in; actions by how
  often you use them; recent searches; trends. New usage counts from the next opening, never while you look.
- **Clipboard link.** Offered while nothing is typed. Android 10+ releases the clipboard only to the focused
  window, so the read happens on window focus, at most once per clip (keyed by its timestamp) to keep Android's
  "pasted from your clipboard" toast to one per copy. Sensitive clips are skipped unread.

**Suggestions** (`SuggestClient`): Google is asked twice at once. `client=chrome-omni` knows websites and
calculator answers, `client=gws-wiz` (what google.com's own box uses) has the better list, with names,
descriptions and pictures. Whichever arrives first is shown. Connections are kept open and warmed up when
the panel opens, so a keystroke costs a round trip rather than a TLS handshake.

**Long press** opens a menu drawn inside the panel's own window (`RowMenu`): a PopupWindow would take window
focus, and the overlay reads focus loss as "dismiss". What is behind it is blurred with a RenderEffect. Moving on
from the long press starts the same system drag a launcher uses, so Android shows its split-screen drop zones.
"To Home" pins a shortcut published by Quick Launch whose intent is the app's own launcher activity.

**Opening** (`PanelEntrance`): the first frame shows the search box as a pill, and the card then grows to its real
height while the results fade in and the window's dimming comes up. The card changes size through layout rather than
being clipped or faded, because One UI's blur follows a view's bounds but not its clipping or transparency; the content
is measured once, so a frame costs next to nothing. A frame that comes late makes the rest of it later, not faster, since
a pause goes unnoticed and a jump doesn't. What can wait does (warming up icons), and what Android may take its time with
isn't asked on the main thread (the clipboard). The keyboard's height is remembered per screen size and kept free
from the first frame (`PanelFrame.expectKeyboard`), so the card doesn't shrink when the keyboard arrives. The place is
kept until the keyboard has come to rest, not just until Android says that it is there: on One UI 9 the panel often
hears that first, and only then does the keyboard slide in from below.

**The keyboard goes, the card grows.** `PanelFrame` follows the keyboard's own animation
(`WindowInsetsAnimation`), so the card's bottom edge goes down with it while the top edge stays put. It goes along only
with a keyboard that it stands on; one that starts out from somewhere else is left to itself. The height in
between is worked out from where it started and where it will end (`ResultsScroll.grown`), and the list is made longer
before the first step: `Composer` only ever adds to its end, so nothing that was showing moves, not even under the
finger that pulled at it. Another request asks for searches that go on with a further word.

**Back** is registered above the keyboard (`BackGesture`, `SearchInput` for Android 12 and older): one swipe closes
the panel, keyboard and all. The keyboard's own hide button, and scrolling the results, only put the keyboard away.

## The glass

One UI has no use for Android's `FLAG_BLUR_BEHIND`; it has its own blur, `SemBlurInfo` on a view, reached by
reflection (`OneUiBlur`). What to know about it:

- Setting it installs a drawable as the view's **background**, replacing what was there. So `GlassCard` has a
  view for the blur, one above it for the tinted shape and its rim, and the content on top.
- It blurs what is behind the **window**. Nothing inside the panel can blur what the panel draws itself.
- A blur without a color curve takes over the last one the compositor used, so a neutral one is always set.
- Calls exist under different names in different versions (`hidden_setRadius`, `setRadius`); all are tried,
  and settings › Look › *Blur details* shows which were found.
- Two regions with different blurs next to each other look wrong, so when the whole screen is blurred the
  card is only the tinted shape.

The Home screen widget gets One UI Home's own glass, which needs three things: `widgetStyle="colorful"` and a
`widgetSize` in the provider XML, and a root view called `@android:id/background` whose background color is
partly see-through.

## The digital assistant

As the assistant app, Quick Launch is a `VoiceInteractionService` (Android 12+; before that, and if it was
chosen under an older version, the button opens `EntryActivity` through `ACTION_ASSIST`). The system keeps that
service bound, so there is no cold start. The session shows no UI of its own: it opens the overlay and waits up to
2.5 s for the picture of the screen, which `ScreenContext` holds in memory until the panel closes. The role also
allows `LauncherApps.getShortcuts`; without it, `Shortcuts` reads apps' fixed shortcuts from their manifests.

Android 17 leaves *Use screenshot* off when an assistant is chosen, and then tells the session that there is no picture
even before showing it. A session that hides itself on that news takes back its own showing, and the button does nothing.
So it is hidden only once it has been shown.

## Samsung's Finder button

Since One UI 6 the Finder that opens from the Home screen is part of One UI Home; the separate Finder app is an empty
shell. With One UI Home as the launcher, a tap on the button doesn't start an activity either: it switches the Home
screen into another state (`FinderScreen`) of the same window. That rules out what usually works. There is no
launch to intercept with a routine or with Shizuku, no component to swap for another, and no setting. A changed
One UI Home can't replace the original without root, and next to it, under another name, it would lose the recent apps
and gesture animations, which Android leaves to the system's own launcher.

So the tap is taken before Home gets it. `FinderService`, an accessibility service, keeps an invisible window
(`ButtonCover`) exactly over the button while it is showing:

- **Where:** `FinderButton` looks for a tappable shape called *Finder*, in One UI Home's own word for it, no taller than
  a button. One UI 9 has two kinds: a small one next to Google's box, and a bar across the screen with a microphone.
  No coordinates or view names are assumed, since those change with the version, the grid and the side of the fold.
  Whatever else is in the shape decides: small things at its far end are the microphone, anything larger is
  somebody else's box, and a switch in the same line makes it a setting that happens to be called Finder.
- **When:** window changes are always reported to the service, changes inside a window only while One UI Home is on the
  screen, and taps while it was the last app to come to the front. The cover goes as soon as the button does (app list,
  folder, notification shade, another app) and once the panel is in place, not before: until then it takes the second of
  two quick taps. Android's list of windows lags by up to half a second, so the first word counts: Home reporting back,
  or the panel closing over it, brings the cover back at once, and a list that still has the closed panel in it is
  ignored.
- **The microphone** asks the phone's speech recognition (`VoiceActivity`, the same request One UI Home itself makes)
  and searches for the answer in Quick Launch. A phone without any keeps Samsung's.
- **Touches meant for something else** go on: every touch makes the service look again, a tap is handed on if the
  button is gone, and a swipe that began on the button is repeated on the Home screen. Holding presses the real button;
  that takes a little longer than a long press elsewhere, so that a slow tap isn't taken for one.
  The cover never goes away under a finger, and if a touch it hands on ends up on the cover again, because Android hadn't
  moved it out of the way yet, it is handed on once more.
- **If a tap gets to Samsung's button anyway:** nothing tells the service at once that something which lay over the Home
  screen has gone, a screen recorder's countdown for instance, so a tap in the half second after that finds no cover.
  One UI Home reports it like any other tap. Quick Launch then opens on top of the Finder that is just coming up, and
  Home is pressed behind it, which closes Finder and which the panel sits out: 0.3 seconds later, since One UI Home ignores
  it any earlier, and not before the panel has the focus, or Finder would take the keyboard with it. Should One UI ever stop
  reporting such taps, Finder itself is recognized by its search box, a little later.

There may be a better way one day: Android 17 QPR2 has a role `android.app.role.SEARCH_ENGINE` (*Default search engine
app*), and a Home screen that takes part shows that app's own widget as its fixed search bar. The role is only open to
search engines on Google's list, apart from what `adb` can do, and as of December 2026 only the Pixel launcher is known
to take part. The widget already says that it can be used like that (`widgetCategory="searchbox"`).

⚙ › *Finder button on the Home screen* › Details shows whether the button was found, and otherwise lists what is on
the lower part of the Home screen, without the names of your apps, ready to copy into a bug report.
`.github/testhome` is a stand-in for One UI Home for trying all this on an emulator.

## Two ways it can appear

| Mode | How | Appearance |
|---|---|---|
| **Instant** (recommended) | Grant **Display over other apps** (⚙ › Setup). | Drawn as a system overlay window: shows on the next frame, no animation at all. |
| Fallback | Nothing to grant. | Android forces a ~330 ms fade on activities that open in their own task, and apps cannot override it. Everything else is identical. |

Instant mode also falls back automatically over apps that hide non-system overlays (Settings,
permission dialogs, some secure screens): if the overlay is not focused within ~0.9 s of drawing,
it steps aside and the activity host opens instead.

## Ctrl+Space from any app (physical keyboards)

Enable **Quick Launch keyboard shortcut** under Settings → Accessibility → Installed apps. ⚙ › *Ctrl+Space*
(also offered in the panel while a keyboard is attached) first shows what the service does and does not see;
*Continue* takes you there.
Ctrl+Space then opens Quick Launch from anywhere, and a second Ctrl+Space closes it.

**If the switch is greyed out with "Restricted setting":** Android 13+ blocks accessibility services
for apps installed outside an app store until you allow it once. Open Settings → Apps → Quick Launch →
⋮ (top right) → *Allow restricted settings*, then go back to Accessibility and enable it.

Two more things to know:

- Android normally uses Ctrl+Space to switch keyboard language. While the shortcut is on, Quick Launch
  takes it instead.
- This works through an accessibility service because that is the only hook that sees a key before the
  system does. The service filters exactly one key combination, subscribes to no accessibility events,
  and cannot read screen content (`canRetrieveWindowContent="false"`). Because it never starts an
  activity, video apps do not drop into picture-in-picture when you open Quick Launch this way.

## Triggering it on Samsung

- **Good Lock → One Hand Operation+**: pick a gesture → *Open app* → Quick Launch.
- **Side key**: Settings → Advanced features → Side button → Double press → Open app → Quick Launch.
- **Android 16 / One UI 8 keyboards**: Settings → General management → Physical keyboard →
  Keyboard shortcuts → assign Meta + a key to Quick Launch.
- Add Quick Launch to *Battery → Never sleeping apps* so One UI keeps the process warm.

## Performance (release build, API 36 emulator, instant mode)

| Metric | Result |
|---|---|
| Trigger → overlay on screen, process warm | 60–90 ms |
| Trigger → overlay on screen, process cold (AOT compiled) | 120–190 ms |
| Our own code in `Application.onCreate` | < 1 ms |
| Keystroke → list updated | < 1 ms, no frames over 16 ms |
| Enter → target activity started | ~9 ms |
| Keyboard after the card (Gboard, emulator) | 200–300 ms, does not block the card |

Why the keyboard is requested *after* the first frame: on Android 15+ an IME requested at window
creation joins the pending window transition, and WindowManager then holds the overlay until the
keyboard has drawn. Requesting it one frame later cut trigger-to-visible from ~300 ms to ~70 ms.

A baseline profile is bundled and installed on first run; Android compiles it during the next idle
background dexopt (usually overnight while charging). To get the fast cold start immediately:

```
adb shell cmd package compile -m speed-profile -f com.garrietta.quicklaunch
```

## Build

```
JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:assembleRelease :app:testDebugUnitTest
adb install -r app/build/outputs/apk/release/app-release.apk
```

Release builds are signed with the key in `keystore.properties` when present, otherwise debug-signed
so the project builds on any machine. minSdk 26, targetSdk 36, Kotlin, Android Views only (no Compose, AppCompat,
Material or RecyclerView: fewer classes to load on a cold start).

## Layout

```
QuickLaunchApp        Application: everything that outlives one showing of the panel
EntryActivity         launcher entry, links, share, text selection; never draws, opens the panel
LaunchActivity        fallback host for the panel (activity window)
VoiceActivity         asks the phone's speech recognition, for the microphone in Samsung's Finder bar
overlay/              OverlayController (TYPE_APPLICATION_OVERLAY window), OverlayRootView
assist/               the digital assistant service and its session, ScreenContext
finder/               Samsung's Finder button: FinderService, FinderButton (where it is), ButtonCover

ui/LauncherPanel      the panel: box, results, keys, opening things
ui/PanelFrame         where the card sits: insets, keyboard, folding, columns
ui/PanelEntrance      the opening animation
ui/PanelGlass         what it looks like: GlassCard, OneUiBlur, darkness behind
ui/FlowController     action mode ("Message · Mom"), step by step
ui/ResultsView        rows, app grids and chip lines from pools; ResultRow, ResultsScroll
ui/RowMenu(s)         the long-press menu and what it offers
ui/IconLoader         app icons, site icons, photos, pictures: off the main thread, cached

results/Composer      what to show and in which order; Commands (typed instructions), Rows (one result each)
search/               TextNormalizer, Ranker, Typo, Match, FrecencyStore, PinStore, PickStore
index/                AppIndex (enumerate, revalidate, snapshot), IndexStore, UsageSource
actions/              CommandParser, Flows, TimeParser, Calc, Units, Currency, WorldClock, DeviceActions,
                      ContactsIndex, Assistants (AI hand-off), AppSearch, SettingsCatalog, ActionRunner
notify/               NotificationListener mirrors notifications into NotificationStore; replies
web/                  SuggestClient, SuggestParser, Trends, Rates, SearchHistory, SearchEngine, Sites, Browser
launch/               AppLauncher, Shortcuts, HomeShortcuts
settings/             Prefs, SetupStep, SettingsActivity, SettingsViews, Updates
shortcut/, widget/    auto-send and Ctrl+Space services, Quick Settings tile, Home screen search bar
```

Messages, prompts and other action text are never sent for suggestions (`Composer.suggestFor` is null then).

## Checking it without a phone

The *UI check* workflow installs a debug build on emulators the size of a folded Fold 8, with Android 15 and with
Android 17, which One UI 9 is made of:

- `.github/ui_check.py` goes through the app together with a small stand-in AI app (`.github/testagent`): what the
  panel showed for each query, pass or fail for hand-offs, auto-send, replies, the assistant and Back.
- `.github/opening_check.py` opens the panel again and again and follows the card frame by frame while the keyboard comes
  up, also in the order of events seen on One UI 9 (`test_ime`).
- `.github/room_check.py` puts the keyboard away and measures the card.
- `.github/finder_check.py` tries Samsung's Finder button and bar on a stand-in for One UI Home (`.github/testhome`),
  which builds them in seven different ways, since how One UI does it isn't known.
- `.github/slip_check.py` taps them at the worst moments, to the millisecond (`Fingers` in the test agent): twice in a
  row, right after the panel or something else has gone, and with no cover at all.

They print crashes and screenshots into the job log; `python3 .github/log_shots.py <job log> <directory>` turns those
back into images. The checks of moments run on a quarter of the pixels, which makes an emulator about as quick as a
phone. One UI's blur and One UI Home itself can't be checked this way.

## Known limits

- Opening Quick Launch over a video app that auto-enters picture-in-picture (YouTube) sends that
  app into PiP. Any activity launched into a new task pauses the foreground app with "user leaving"
  semantics, which is the PiP trigger, and only the caller could suppress it. Opening it as the digital
  assistant or with Ctrl+Space never starts an activity and avoids this.

- Background-activity-launch from an overlay relies on the "visible overlay window" exemption.
  Android logs it as allowed on API 36; if a future release removes it, the fallback activity
  mode still works.
- Gboard rebuilds its keyboard view on every show (150–500 ms on the emulator). Samsung Keyboard
  behaves differently; measure on device.

## License

GPL-3.0. See [LICENSE](../LICENSE).
