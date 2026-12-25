#!/usr/bin/env python3
"""Taps on Samsung's Finder button at the worst moments: twice in a row, right after the panel has closed, right after
something else has gone from the screen, and with nothing over the button at all. Every one of them has to end with Quick
Launch in front and Finder closed. Run by .github/workflows/ui-check.yml.
"""
from homescreen import *

BAR, PILL, MIC = (200, 800), (495, 800), (527, 800)
notes = {}
cover_used = True
pictured = set()

set_up()
# A quarter of the pixels: that makes an emulator about as quick as a phone.
sh('wm size 624x986')
sh('wm density 210')
time.sleep(4)
install_home()
say('Android', sh('getprop ro.build.version.release'), sh('getprop ro.build.version.sdk_full') or sh('getprop ro.build.version.sdk'))
APK = sh(f'pm path {AGENT}').splitlines()[0].split(':', 1)[1]
sh(f'appops set {AGENT} SYSTEM_ALERT_WINDOW allow')


def fingers(*what):
    out = sh(f'CLASSPATH={APK} app_process / ql.testagent.Fingers {" ".join(map(str, what))} 2>&1')
    if out:
        say('!!', out[-600:])


def tap_at(at):
    return f'tap:{at[0]},{at[1]}'


def uptime():
    return int(float(sh('cat /proc/uptime').split()[0]) * 1000)


def settle():
    """Home, until the button is covered again or, without a cover, for a while: the news of Home comes late."""
    home()
    for _ in range(12):
        time.sleep(0.3)
        if not cover_used or covered() and not panel_open():
            break
    time.sleep(0.3)


def ready(s, cover_on=True):
    global cover_used
    cover_used = cover_on
    prefs(**BASE, **DONE, **({} if cover_on else dict(test_cover=0)))
    service(f'{PKG}/{FINDER}')
    style(s, 0.5)
    time.sleep(1)
    if cover_on:
        expect(f'{s}: the button is covered to begin with', covered(), finder_log())


def short(seen):
    """What the logs say, in milliseconds from the first line, without the contents of the panel."""
    keep = [(t, w) for t, w in seen if not re.match(r'frame:|slide:|rows for|composed|revalidate| ', w)]
    return ' / '.join(f'{t - seen[0][0]} {w}' for t, w in keep)[:1500]


def too_early(gone, ms):
    """The touch came before, or this soon after, [gone]: what was on the screen until then may still have got it."""
    after = between(gone, 'FINGER DOWN')
    return after is None or after < ms


def keyboard_requests(most=10):
    """What Android remembers of the last times that somebody asked for the keyboard, or for it to go."""
    text = sh('dumpsys input_method')
    at = text.find('ImeTracker')
    return [l.strip()[:300] for l in text[max(at, 0):].splitlines() if 'REQUEST' in l or 'phase=' in l or 'reason=' in l][-most * 2:]


def finders(seen):
    """How many of Samsung's are open."""
    return sum('FINDER OPENED' in w for _, w in seen) - sum('FINDER CLOSED' in w for _, w in seen)


def outcome(group, what, last_touch='FINGER UP', may_be_lost=False):
    """Looks at what has come of it, 2.5 seconds later, and puts everything back for the next one."""
    time.sleep(2.5)
    if panel_open():  # the first time after the app was stopped takes an emulator longer
        until(lambda: keyboard_up() and finders(moments()) == 0, 6)
    seen = moments()
    up = panel_open()
    keys = keyboard_up()
    t = lambda name, last=False, after=0: next((x for x, w in (reversed(seen) if last else seen) if name in w and x >= after), None)
    tapped = t(last_touch, last=True)
    drawn = t('overlay first draw', last=True)
    slipped = t('FINDER TAPPED', last=True)
    left = finders(seen)
    took = drawn - tapped if drawn and tapped and drawn >= tapped else None
    lost = not slipped and not any('a tap' in w for _, w in seen)
    n = notes.setdefault(group, dict(tries=0, slips=0, lost=0, moved=0, took=[], slip_took=[]))
    # The card has gone after a keyboard that went away for a moment.
    if slipped and up and any(re.match(r'slide: keyboard \d{1,2},|no keyboard came', w) for _, w in seen):
        n['moved'] += 1
        say('    the card has moved: ' + ' / '.join(f'{t - seen[0][0]} {w}' for t, w in seen if re.match(r'slide:|no keyboard|finder:|overlay|FINDER', w))[:2500])
    n['tries'] += 1
    n['slips'] += slipped is not None
    if took is not None:
        n['slip_took' if slipped else 'took'].append(took)
    ok = up and left == 0
    if not ok and lost and may_be_lost:
        n['lost'] += 1
        say(f'{group}, {what}: nobody got the tap')
        ok = True
    else:
        expect(f'{group}, {what}: Quick Launch is open and Finder is not', ok and (keys or not up), f'panel {up}, keyboard {keys}, Finders open {left}, slipped {slipped is not None}, {took} ms')
    if not ok:
        say('    in front:', sh('dumpsys window | grep -E "mCurrentFocus|mFocusedApp"').strip()[:300])
        if group not in pictured:
            pictured.add(group)
            shot(group.replace(', ', '-').replace(' ', '-'), 0, log=False)
    if not ok or not up:
        say('    ' + short(seen))
    if up and not keys:
        say('    ' + short(seen))
        for l in keyboard_requests():
            say('    ' + l)
    settle()
    return ok


def again(group):
    n = notes[group]
    mid = lambda v: f'{sorted(v)[len(v) // 2]} ms (up to {max(v)})' if v else '-'
    say(f'== {group}: {n["tries"]} tries, {n["slips"]} got past the cover (the card moved in {n["moved"]}), {n["lost"]} lost; to the first frame of the panel {mid(n["took"])}, after a slip {mid(n["slip_took"])}')


# The first time everything takes longer.
prefs(**BASE, **DONE)
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
time.sleep(12)
home()

for s in ('plain', 'bar'):
    at = PILL if s == 'plain' else BAR
    ready(s)
    fingers(tap_at(at))
    time.sleep(5)
    settle()
    for i in range(4):
        clear_log()
        fingers(tap_at(at))
        outcome(f'{s}, one tap', i + 1)
    again(f'{s}, one tap')
    for gap in (30, 60, 90, 120, 160, 200, 250, 300):
        clear_log()
        fingers(tap_at(at), gap, tap_at(at))
        outcome(f'{s}, two taps', f'{gap} ms apart')
    again(f'{s}, two taps')

# The panel is put away with Back or Home, and the next tap follows on its heels. One that comes before it is gone is for it.
# Android passes on the news of Home half a second late.
for code, called, wait in ((4, 'Back', 0), (3, 'Home', 500)):
    for gap in (wait + g for g in (30, 60, 100, 150, 200, 300, 450)):
        fingers(tap_at(BAR))
        time.sleep(2.5)
        if not panel_open():
            say('!! not open to begin with')
        clear_log()
        fingers(f'key:{code}', gap, tap_at(BAR))
        time.sleep(0.5)
        gone, down = between('KEY', 'overlay closed'), between('KEY', 'FINGER DOWN')
        # The panel's keyboard may still be there then, on an emulator for longer than on a phone. Faster than that nobody
        # is; what counts is that Finder doesn't get it.
        outcome(f'{called} and a tap', f'{gap} ms later (closed after {gone} ms, touched after {down})', may_be_lost=too_early('overlay closed', 350))
    again(f'{called} and a tap')

# Something that covers the whole screen for a while, like the countdown of the screen recorder.
for s in ('bar', 'drawnbar'):
    if s != 'bar':
        ready(s)
    for late in (0, 30, 60, 100, 150, 200, 300, 450, 700):
        clear_log()
        gone = uptime() + 3500
        sh(f'am broadcast -n {AGENT}/.AgentReceiver -a ql.testagent.COUNTDOWN --el until {gone}')
        fingers(f'at:{gone + late}', tap_at(BAR))
        outcome(f'{s}, something gone', f'tapped {late} ms later', may_be_lost=too_early('COUNTDOWN GONE', 120))
        time.sleep(1.2)
    again(f'{s}, something gone')

# Nothing over the button at all, so that every tap gets to Finder. The bar that draws itself doesn't even report it.
for s in ('plain', 'bar', 'split', 'drawnbar'):
    ready(s, cover_on=False)
    at = PILL if s == 'plain' else BAR
    for i in range(5):
        clear_log()
        fingers(tap_at(at))
        outcome(f'{s}, not covered', i + 1)
    for gap in (100, 200):
        clear_log()
        fingers(tap_at(at), gap, tap_at(at))
        outcome(f'{s}, not covered', f'two taps {gap} ms apart')
    again(f'{s}, not covered')
ready('bar', cover_on=False)
fingers(tap_at(BAR))  # the first time takes longer, and Back would be too early for the panel
time.sleep(5)
settle()
clear_log()
fingers(tap_at(BAR), 900, 'key:4')
time.sleep(2.5)
expect('closed again soon after a slip: Home as it was', not panel_open() and 'FINDER CLOSED' in told(), f'{told()} {finder_log()}')
before = short(moments())
clear_log()
fingers(tap_at((100, 375)))
time.sleep(1)
expect('and it reacts', told() == ['ICON App 0'], f'{told()} after {before}')
for g in notes:
    again(g)
report(PKG, ONE_UI_HOME)
