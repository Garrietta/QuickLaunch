#!/usr/bin/env python3
"""The panel growing into the room a keyboard leaves. Run by .github/workflows/ui-check.yml."""
from phone import *

SCREEN = 1972

set_up()


def card():
    """Top and bottom edge of the card on the screen."""
    sh('uiautomator dump /sdcard/ui.xml')
    m = re.search(r'resource-id="' + re.escape(PKG) + r':id/content"[^>]*bounds="\[-?\d+,(-?\d+)\]\[-?\d+,(-?\d+)\]"', sh('cat /sdcard/ui.xml'))
    return (int(m.group(1)), int(m.group(2))) if m else (-1, -1)


def show(q):
    if q:
        query(q)
    else:
        sh(f'am start -n {PKG}/{JAVA}.EntryActivity')


def hide_keyboard():
    sh('input tap 112 1910')  # its own button for that


def until(met, seconds=20):
    """The emulator is slow at times, so wait for things rather than for a while."""
    end = time.time() + seconds
    while not met() and time.time() < end:
        time.sleep(0.7)
    return met()


def settled():
    """The card, once it has stopped moving."""
    before = None
    for _ in range(12):
        now = card()
        if now == before and now[0] >= 0:
            break
        before = now
        time.sleep(0.7)
    return now


prefs(**BASE, **DONE)
show('')
time.sleep(15)  # the emulator is still busy starting up
for _ in range(5):  # live suggestions are a large part of the list, and the network takes its time as well
    query('weather')
    if wait_for('{Edit in search box}', 15):
        break
    home()
    sh('svc wifi disable')
    time.sleep(2)
    sh('svc wifi enable')
    time.sleep(10)
expect('live suggestions are there', '{Edit in search box}' in rows())
home()
for bottom in (True, False):
    for q in ('', 'finder', 'youtube', 'mom'):
        name = f"box at the {'bottom' if bottom else 'top'}, '{q}'"
        prefs(**BASE, **DONE, bar_bottom=bottom)
        show('')
        until(keyboard_up)
        for _ in range(4):  # opened again while open; and once more if the keyboard took so long that the list grew without it
            show(q)
            until(keyboard_up)
            time.sleep(4)
            tight, had = settled(), rows()
            if keyboard_up() and had and not any(more in had for more in ('More apps]', 'Search in]')):
                break
        expect(f'{name}: keyboard is up', keyboard_up())
        tag = f"{'bottom' if bottom else 'top'}-{q or 'empty'}"
        shot(f'10-{tag}-keyboard', 0, log=False)
        clear_log()
        hide_keyboard()
        until(lambda: not keyboard_up())
        time.sleep(3)
        wide, has = settled(), rows()
        shot(f'11-{tag}-room', 0.5, log=bottom)
        slide = [tuple(map(int, m)) for m in re.findall(r'slide: keyboard (\d+), card (\d+)\.\.(\d+)', app_log())]
        say(f'{name}: card {tight} -> {wide}, rows {len(had.splitlines())} -> {len(has.splitlines())}, on the way: {slide[:3]} … {slide[-2:]}')
        expect(f'{name}: the card ends at the bottom of the screen' if bottom else f'{name}: the card goes on further down',
               wide[1] > SCREEN - 130 if bottom else wide[1] > tight[1] + 80, f'{tight} -> {wide}')
        expect(f'{name}: and its top edge has not come down', wide[0] <= tight[0] + 4, f'{tight} -> {wide}')
        ago = lambda s: re.sub(r'\(\d+m\)', '(m)', s)  # how old a notification is
        expect(f'{name}: more is listed, after what was there', ago(has).startswith(ago(had)) and len(has) > len(had), f'{had[-200:]!r} -> {has[len(had) - 200:][:500]!r}')
        expect(f'{name}: the card moves with the keyboard', len(slide) >= 3, str(len(slide)))
        if slide:
            expect(f'{name}: the top edge stays put on the way', max(t for _, t, _ in slide) <= tight[0] + 4, str(slide)[:600])
        sh(f"input tap 500 {wide[1] - 70 if bottom else wide[0] + 70}")  # into the search box
        expect(f'{name}: a tap on the box brings the keyboard back', until(keyboard_up))
        clear_of_keyboard(f'after coming back, {name}')
        home()
flush_shots()

# Half way, at a fifth of the speed.
sh('settings put global animator_duration_scale 6')
prefs(**BASE, **DONE, bar_bottom=True)
show('finder')
time.sleep(12)
sh('input tap 112 1910')
for i in range(3):
    shot(f'12-half-way-{i}', 0, log=False)
time.sleep(3)
home()
sh('settings put global animator_duration_scale 1')
flush_shots()

# Pulling at the results does the same, even when all of them are showing.
prefs(**BASE, **DONE, bar_bottom=True)
query('15% of 80')
time.sleep(6)
top, bottom = card()
sh(f'input swipe 600 {top + 100} 600 {top + 260} 250')
time.sleep(3)
expect('pulling at the results puts the keyboard away', panel_open() and not keyboard_up())
home()

report(PKG)
