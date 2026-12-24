#!/usr/bin/env python3
"""Samsung's Finder button and Finder bar opening Quick Launch, tried on a stand-in for One UI Home (.github/testhome).
Run by .github/workflows/ui-check.yml.
"""
from phone import *

ONE_UI_HOME = 'com.sec.android.app.launcher'
FINDER = f'{JAVA}.finder.FinderService'
PILL = (990, 1600)
BAR = (400, 1600)  # in the wide bar, and in Google's box when that is there
MIC = (1055, 1600)

# Where Finder is in each kind of Home screen the stand-in can put up: a button next to Google's box, or a wide bar.
BUTTON = '[844,1537][1143,1667]'
KINDS = {
    'plain': BUTTON, 'ids': BUTTON, 'row': BUTTON, 'drawn': BUTTON,
    'bar': '[104,1537][1144,1667]', 'split': '[104,1537][1124,1667]', 'drawnbar': '[104,1537][1143,1667]',
}
WIDE = ('bar', 'split', 'drawnbar')

set_up()


def told():
    """What the stand-in Home has been asked to do since the log was cleared."""
    text = subprocess.run(['adb', 'logcat', '-d', '-s', 'QLHOME:I'], capture_output=True, text=True, errors='replace').stdout
    return [l.split('QLHOME', 1)[1].split(': ', 1)[-1].strip() for l in text.splitlines() if 'QLHOME' in l]


def finder_log():
    return ' / '.join(l[6:18] + ' ' + l.split('finder: ', 1)[1] for l in app_log().splitlines() if 'finder: ' in l)[-900:]


def cover():
    """Where the invisible button is on the screen, None when it isn't."""
    for b in sh('dumpsys window windows').split('Window #'):
        if b and 'Finder button cover' in b.splitlines()[0] and 'isVisible=true' in b:
            m = re.search(r'\bframe=(\[-?\d+,-?\d+\]\[-?\d+,-?\d+\])', b)
            return m.group(1) if m else '?'
    return None


def covered():
    return cover() is not None


def moments():
    """The stand-in's log and the app's, in order: (milliseconds of the day, what)."""
    text = subprocess.run(['adb', 'logcat', '-d', '-s', 'QLHOME:I', 'QLAGENT:I', 'QL:D'], capture_output=True, text=True, errors='replace').stdout
    out = []
    for l in text.splitlines():
        m = re.match(r'\d\d-\d\d (\d\d):(\d\d):(\d\d)\.(\d\d\d) .*? (QL\w*)\s*: (.*)', l)
        if m:
            h, mi, s, ms = map(int, m.groups()[:4])
            out.append((((h * 60 + mi) * 60 + s) * 1000 + ms, m.group(6)))
    return out


def between(first, then):
    """Milliseconds from one thing in the log to the next that comes after it, None if they weren't there."""
    seen = moments()
    a = next((t for t, w in seen if first in w), None)
    b = next((t for t, w in seen if a is not None and t >= a and then in w), None)
    return b - a if b is not None else None


def press(ms=0, at=PILL):
    x, y = at
    sh(f'input swipe {x} {y} {x} {y} {ms}' if ms else f'input tap {x} {y}')


def style(s):
    sh(f'am start -n {ONE_UI_HOME}/ql.testhome.Launcher --es style {s}')
    time.sleep(3)


r = subprocess.run(['adb', 'install', '-r', '-g', '.github/testhome/build/outputs/apk/debug/testhome-debug.apk'], capture_output=True, text=True)
say('stand-in One UI Home', r.stdout.strip()[-80:], r.stderr.strip()[-300:])
say(sh(f'cmd package set-home-activity {ONE_UI_HOME}/ql.testhome.Launcher'))
home()
prefs(**BASE, **DONE)
style('plain')
clear_log()
press()
time.sleep(2)
expect('without the service the button opens Finder', 'FINDER OPENED' in told() and not panel_open(), str(told()))
home()

prefs(**BASE, setup_dismissed=['overlay', 'notifications', 'contacts', 'usage'])
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
time.sleep(5)
expect('the panel suggests it on a phone with One UI Home', 'Open with Samsung’s Finder button' in rows(), rows()[-600:])
shot('20-suggested', 0.5, log=False)
tap('Open with Samsung’s Finder button')
shot('21-disclosure', 2.5, log=False)
key(4)
home()

prefs(**BASE, **DONE)
style('plain')
service(f'{PKG}/{FINDER}')
# Only the stand-in is to answer when speech recognition is asked for.
listeners = sorted(set(re.findall(r'^\s*([\w.]+)/', sh('cmd package query-activities --brief -a android.speech.action.RECOGNIZE_SPEECH'), re.M)) - {AGENT})
say('speech recognition by', listeners)
for l in listeners:
    say(sh(f'pm disable-user --user 0 {l}'))
for s, place in KINDS.items():
    wide = s in WIDE
    at = BAR if wide else PILL
    style(s)
    where = cover()
    expect(f'{s}: Finder is covered on the Home screen, all of it and nothing else', where == place, f'{where} {finder_log()}')
    clear_log()
    press(at=at)
    time.sleep(2)
    expect(f'{s}: a tap on it opens Quick Launch', panel_open(), f'{told()} {finder_log()}')
    expect(f'{s}: and Finder never hears of it', not any('FINDER' in t for t in told()), str(told()))
    expect(f'{s}: the cover is out of the way of the panel', not covered())
    if s in ('plain', 'bar'):
        shot(f'22-opened-from-{s}', 1.5, log=False)
    key(4)
    time.sleep(1.2)
    expect(f'{s}: covered again once the panel has closed', not panel_open() and covered(), finder_log())
    press(at=at)
    time.sleep(2)
    expect(f'{s}: and works a second time', panel_open() and not any('FINDER' in t for t in told()), str(told()))
    home()
    time.sleep(1)
    clear_log()
    press(at=MIC if wide else BAR)
    if not wide:
        time.sleep(1)
        expect(f"{s}: Google's box next to it is as it was", told() == ['GOOGLE'] and not panel_open(), f'{told()} {finder_log()}')
        continue
    wait_for("'youtube'", 8)
    time.sleep(1.5)
    expect(f'{s}: its microphone listens, and Quick Launch searches for what it heard',
           'LISTENING' in agent_log() and panel_open() and first() == 'YouTube' and not told(), f'{agent_log()[-200:]} {first()!r} {told()} {finder_log()}')
    expect(f'{s}: with the keyboard there to go on typing', keyboard_up())
    if s == 'bar':
        shot('22-heard', 0.5, log=False)
    home()
    time.sleep(1)

# Nothing on the phone that listens: then Samsung's own way is better than none.
style('bar')
sh(f'pm disable-user --user 0 {AGENT}')
clear_log()
press(at=MIC)
time.sleep(4)
expect("without speech recognition the microphone is Samsung's", told()[:2] == ['MIC', 'FINDER OPENED'] and 'FINDER CLOSED' not in told() and not panel_open(), f'{told()} {finder_log()}')
sh(f'pm enable {AGENT}')
for l in listeners:
    sh(f'pm enable {l}')
key(4)
time.sleep(1)
key(4)
time.sleep(2)
clear_log()
sh('input swipe 950 1600 300 1600 150')
time.sleep(1.5)
expect('a swipe along the bar turns the page', [t[:4] for t in told()] == ['PAGE'], f'{told()} {finder_log()}')
clear_log()
sh('input swipe 600 1600 600 1000 150')
time.sleep(1.5)
expect('and one up from it opens the app list', told() == ['DRAWER OPENED'], f'{told()} {finder_log()}')
home()
time.sleep(1.5)

style('plain')
clear_log()
sh(f'input swipe {PILL[0]} {PILL[1]} {PILL[0]} {PILL[1] - 600} 150')
time.sleep(1.5)
expect('a swipe up that begins on the button opens the app list', told() == ['DRAWER OPENED'], f'{told()} {finder_log()}')
expect('nothing is covered there', not covered(), finder_log())
press()
time.sleep(1)
expect('and a tap at that place is for the app there', told()[-1:] == ['ICON Drawer 19'], str(told()))
clear_log()
press(at=(600, 1820))
time.sleep(3)
expect("the app list's own search stays as it is", 'FINDER OPENED' in told() and 'FINDER CLOSED' not in told() and not panel_open(), f'{told()} {finder_log()}')
home()
time.sleep(1.5)
clear_log()
sh(f'input swipe {PILL[0]} {PILL[1]} {PILL[0] - 600} {PILL[1]} 150')
time.sleep(1.5)
expect('a swipe sideways turns the page', [t[:4] for t in told()] == ['PAGE'], f'{told()} {finder_log()}')
clear_log()
sh('input swipe 600 1500 600 900 150')
time.sleep(0.45)
press()
time.sleep(1.5)
expect('a tap right after the app list opened is not swallowed', 'ICON Drawer 19' in told(), f'{told()} {finder_log()}')
home()
time.sleep(1.5)

style('behind')
expect('covered as usual on a Home screen that stays put behind the app list', covered(), finder_log())
sh('input swipe 600 1500 600 900 150')
time.sleep(0.5)
clear_log()
press()
time.sleep(1.5)
expect('a tap in that list goes to the app there', told() == ['ICON Drawer 19'] and not panel_open(), f'{told()} {finder_log()}')
time.sleep(1)
expect('and the cover is gone', not covered(), finder_log())
key(4)
time.sleep(1.5)
expect('until the list is closed', covered(), finder_log())
clear_log()
press()
time.sleep(2)
expect('when it works again', panel_open() and not any('FINDER' in t for t in told()), str(told()))
home()
style('plain')

clear_log()
press(900)
time.sleep(4)
expect('holding the button opens Finder, and it stays', 'FINDER OPENED' in told() and 'FINDER CLOSED' not in told() and not panel_open(), f'{told()} {finder_log()}')
key(4)
time.sleep(1)
key(4)
time.sleep(2)
expect('covered again after Finder', covered(), finder_log())

# Another app in front, right after it opened and a little later. An app that is still opening may miss a touch, but
# whatever ends on the cover has to be handed on.
for wait in (0, 0, 0.1, 0.25):
    home()
    clear_log()
    sh(f'am start -n {AGENT}/.ChatActivity')
    for _ in range(40):
        if 'ChatActivity' in sh('dumpsys window | grep mCurrentFocus'):
            break
    time.sleep(wait)
    press()
    time.sleep(2)
    mine, its = finder_log().count('a tap on'), agent_log().count('TOUCH')
    expect(f'a tap in an app that has just opened is its own ({wait} s)', its == 1 or not mine, f'{mine} {its} {told()} {finder_log()}')
    clear_log()
    press()
    time.sleep(1)
    expect('and so is one a little later', agent_log().count('TOUCH') == 1 and not panel_open() and not covered(), f'{told()} {finder_log()}')
clear_log()
key(3)
time.sleep(0.5)
press()
time.sleep(3)
expect('back on Home and tapped at once', panel_open(), f'{told()} {finder_log()}')
key(4)
time.sleep(1.5)
clear_log()
press(at=(200, 750))
time.sleep(1)
expect('and Home is as it was', told() == ['ICON App 0'], str(told()))

sh(f'am start -n {ONE_UI_HOME}/ql.testhome.HomeSettings')
time.sleep(2)
clear_log()
press()
time.sleep(1.5)
expect("the switch called Finder in Home's settings is left alone", told() == ['SWITCH'] and not panel_open(), f'{told()} {finder_log()}')
home()
sh('cmd statusbar expand-notifications')
time.sleep(2)
expect('nothing is covered under the notification shade', not covered(), finder_log())
sh('cmd statusbar collapse')
time.sleep(2)
expect('and covered again when it is gone', covered(), finder_log())

# Folded out and back.
sh('wm size 1300x1972')
time.sleep(3)
expect('covered after the screen changed its shape', covered(), finder_log())
sh('wm size 1248x1972')
time.sleep(3)

# The tap gets through after all: as if the cover came too late.
prefs(**BASE, **DONE, test_cover=0)
service(f'{PKG}/{FINDER}')
style('plain')
for s in ('plain', 'bar', 'drawnbar'):
    style(s)
    clear_log()
    press(at=BAR if s in WIDE else PILL)
    time.sleep(4)
    late = between('FINDER TAPPED', 'overlay first draw')
    expect(f'{s}: when Finder opens anyway, Quick Launch opens on top of it', panel_open() and 'FINDER OPENED' in told(), f'{told()} {finder_log()}')
    say(f'{s}: {late} ms after the tap')
    expect(f'{s}: without waiting for Finder to be gone', late is not None and late < (between('FINDER TAPPED', 'FINDER CLOSED') or 9999), f'{late}')
    expect(f'{s}: Finder is closed behind it', 'FINDER CLOSED' in told(), f'{told()} {finder_log()}')
    expect(f'{s}: and Quick Launch stays, with the keyboard', panel_open() and keyboard_up(), finder_log())
    if s == 'bar':
        shot('24-slipped', 0.5, log=False)
    key(4)
    time.sleep(1.5)
    clear_log()
    press(at=(200, 750))
    time.sleep(1)
    expect(f'{s}: with the Home screen behind it', told() == ['ICON App 0'], str(told()))

# One after the other as quickly as it goes, and right after something else has gone from the screen: wherever the cover
# is by then, the tap has to end in Quick Launch.
prefs(**BASE, **DONE)
service(f'{PKG}/{FINDER}')
sh(f'appops set {AGENT} SYSTEM_ALERT_WINDOW allow')
style('bar')
slips = 0
press(at=BAR)
time.sleep(2.5)
for wait in (0.02, 0.05, 0.1, 0.15, 0.2, 0.3, 0.5, 0.8):
    clear_log()
    sh(f'input keyevent 4 & sleep {wait}; input tap {BAR[0]} {BAR[1]}; wait')
    time.sleep(3)
    slipped = 'FINDER TAPPED' in told()
    slips += slipped
    expect(f'closed and tapped again after {wait} s: open', panel_open() and ('FINDER CLOSED' in told()) == ('FINDER OPENED' in told()), f'slipped: {slipped} {told()} {finder_log()}')
    if not panel_open():
        press(at=BAR)
        time.sleep(2.5)
say(f'{slips} of 8 got past the cover')
home()
time.sleep(1.5)
slips = 0
for wait in (0, 0.04, 0.08, 0.12, 0.2, 0.35, 0.6):
    clear_log()
    sh(f'am broadcast -n {AGENT}/.AgentReceiver -a ql.testagent.COUNTDOWN --ei ms 2000')
    sh(f'sleep {1.9 + wait}; input tap {BAR[0]} {BAR[1]}')
    time.sleep(3.5)
    gone = between('COUNTDOWN GONE', 'FINDER TAPPED') or between('COUNTDOWN GONE', 'a tap on')
    slipped = 'FINDER TAPPED' in told()
    slips += slipped
    expect(f'tapped {gone} ms after a window over it had gone: open', panel_open() and ('FINDER CLOSED' in told()) == ('FINDER OPENED' in told()), f'slipped: {slipped} {told()} {finder_log()}')
    home()
    time.sleep(1.5)
say(f'{slips} of 7 got past the cover')

# Settings: what it says about itself.
prefs(**BASE, **DONE)
service(f'{PKG}/{FINDER}')
style('plain')
sh(f'am start -n {PKG}/{JAVA}.settings.SettingsActivity')
time.sleep(4)
sh('input swipe 620 1500 620 900 700')
shot('23-settings', 1.5, log=False)
home()

# The shrunk build that gets installed on phones.
RELEASE = 'com.garrietta.quicklaunch'
r = subprocess.run(['adb', 'install', '-r', '-g', 'app/build/outputs/apk/release/app-release.apk'], capture_output=True, text=True)
say('release build', r.stdout.strip()[-80:], r.stderr.strip()[-300:])
sh(f'appops set {RELEASE} SYSTEM_ALERT_WINDOW allow')
sh(f'am force-stop {PKG}')
service(f'{RELEASE}/{FINDER}')
for s in ('plain', 'drawn', 'bar'):
    style(s)
    clear_log()
    press(at=BAR if s in WIDE else PILL)
    time.sleep(3)
    expect(f'release build, {s}: the button opens Quick Launch', panel_open() and not any('FINDER' in t for t in told()), str(told()))
    home()
service('', on=False)
flush_shots()

report(RELEASE, ONE_UI_HOME)
