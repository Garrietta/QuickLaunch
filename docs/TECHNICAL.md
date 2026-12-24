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
is measured once, so a frame costs next to nothing. The keyboard's height is remembered per screen size and kept free
from the first frame (`PanelFrame.expectKeyboard`), so the card doesn't shrink when the keyboard arrives.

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
overlay/              OverlayController (TYPE_APPLICATION_OVERLAY window), OverlayRootView
assist/               the digital assistant service and its session, ScreenContext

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

The *UI check* workflow installs a debug build on an emulator the size of a folded Fold 8 together with a small
stand-in AI app (`.github/testagent`), runs `.github/ui_check.py`, and prints what the panel showed for each
query, pass or fail for hand-offs, auto-send, replies, the assistant and Back, crashes, and the screenshots.
`python3 .github/log_shots.py <job log> <directory>` turns those back into images. One UI's blur can't be
checked this way; the emulator uses Android's own.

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
