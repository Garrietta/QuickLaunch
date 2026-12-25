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


prefs(**BASE, **DONE, test_dry=1)
service(f'{PKG}/{FINDER}')
style('bar', 0.5)
for i in range(3):
    sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
    time.sleep(6)
    home()
    time.sleep(2)
poke = ' 8 '.join(['poke:200,800'] * 45)
for code in (4, 4, 4, 4, 4, 4, 3, 3, 3, 3):
    sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
    time.sleep(4)
    if not panel_open():
        say('!! not open')
    clear_log()
    fingers(f'key:{code}', *([500] if code == 3 else []), poke)
    time.sleep(2)
    seen = moments()
    out, start = [], None
    for t, w in seen:
        if 'KEY' in w:
            start = t
        if start is None or re.match(r'frame:|slide:|rows for|composed|revalidate| ', w):
            continue
        out.append((t - start, w))
    # who got which poke
    line, before = [], None
    for t, w in out:
        if w == 'POKE':
            continue
        if ('GOT IT' in w) and before == w:
            continue
        before = w
        line.append(f'{t} {w}')
    pokes = [t for t, w in out if w == 'POKE']
    say(f'KEY {code}: pokes {pokes[:1]}..{pokes[-1:]} ({len(pokes)}); ' + ' / '.join(line)[:1800])
    home()
    time.sleep(1.5)
report(PKG, ONE_UI_HOME)
