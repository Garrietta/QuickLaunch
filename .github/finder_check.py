#!/usr/bin/env python3
"""Samsung's Finder button and Finder bar opening Quick Launch, tried on a stand-in for One UI Home (.github/testhome).
Run by .github/workflows/ui-check.yml.
"""
from homescreen import *

PILL = (990, 1600)
BAR = (400, 1600)  # in the wide bar, and in Google's box when that is there
MIC = (1055, 1600)

# Where Finder is in each kind of Home screen the stand-in can put up: a button next to Google's box, or a wide bar.
BUTTON = '[844,1537][1143,1667]'
KINDS = {
    'plain': BUTTON, 'ids': BUTTON, 'row': BUTTON, 'drawn': BUTTON,
    'bar': '[104,1537][1144,1667]', 'split': '[104,1537][1124,1667]', 'drawnbar': '[104,1537][1143,1667]',
}

set_up()


def press(ms=0, at=PILL):
    x, y = at
    sh(f'input swipe {x} {y} {x} {y} {ms}' if ms else f'input tap {x} {y}')


install_home()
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
    for _ in range(8):  # it stays until the panel gets the touches, which takes long the first time
        if not covered():
            break
        time.sleep(0.5)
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
    mine, its = finder_log().count('a tap'), agent_log().count('TOUCH')
    expect(f'a tap in an app that has just opened is its own ({wait} s)', its == 1 or not mine, f'{mine} {its} {told()} {finder_log()}')
    if panel_open():
        key(4)
        time.sleep(1.5)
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
    for _ in range(8):  # its first start takes a while
        time.sleep(1)
        if panel_open():
            break
    expect(f'release build, {s}: the button opens Quick Launch', panel_open() and not any('FINDER' in t for t in told()), str(told()))
    home()
service('', on=False)
flush_shots()

report(RELEASE, ONE_UI_HOME)
