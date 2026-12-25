#!/usr/bin/env python3
"""The panel opening again and again: from its first frame on the card has to stay where it belongs, just above the
place the keyboard is about to take. Run by .github/workflows/ui-check.yml.
"""
from phone import *
import cv2

ONE_UI_HOME = 'com.sec.android.app.launcher'
FINDER = f'{JAVA}.finder.FinderService'
BAR = (400, 1600)

set_up()


def record(seconds):
    """Films the screen while the next things happen; the frames come from film()."""
    return subprocess.Popen(['adb', 'shell', f'screenrecord --time-limit {seconds} --bit-rate 20000000 /sdcard/film.mp4'])


def film(name, recorder, first_ms=0, last_ms=99999, most=24):
    """A contact sheet of the film: every frame of it that differs from the one before, with its time."""
    recorder.wait()
    time.sleep(1)
    subprocess.run(['adb', 'pull', '/sdcard/film.mp4', '/tmp/film.mp4'], capture_output=True)
    v = cv2.VideoCapture('/tmp/film.mp4')
    pictures, before = [], None
    while True:
        ok, f = v.read()
        if not ok:
            break
        ms = v.get(cv2.CAP_PROP_POS_MSEC)
        small = cv2.resize(f, (208, int(f.shape[0] * 208 / f.shape[1])), interpolation=cv2.INTER_AREA)
        if before is not None and cv2.absdiff(small, before).mean() < 0.25:
            continue
        before = small
        if first_ms <= ms <= last_ms:
            pictures.append((ms, small))
    say(f'{name}: {len(pictures)} different frames')
    pictures = pictures[:most]
    if not pictures:
        return
    h, w = pictures[0][1].shape[:2]
    across = 12
    sheet = Image.new('RGB', (across * (w + 4), ((len(pictures) - 1) // across + 1) * (h + 4)), 'white')
    for i, (ms, p) in enumerate(pictures):
        cv2.putText(p, f'{ms:.0f}', (4, 14), cv2.FONT_HERSHEY_SIMPLEX, 0.45, (0, 255, 255), 1, cv2.LINE_AA)
        sheet.paste(Image.fromarray(cv2.cvtColor(p, cv2.COLOR_BGR2RGB)), (i % across * (w + 4), i // across * (h + 4)))
    emit(name, sheet, 1.0, 80)


def moments():
    """What the app's log says about the last opening: (milliseconds since its first frame, what)."""
    out, start = [], None
    for l in app_log().splitlines():
        m = re.match(r'\d\d-\d\d (\d\d):(\d\d):(\d\d)\.(\d\d\d) .*? QL\s*: (.*)', l)
        if not m:
            continue
        h, mi, s, ms = map(int, m.groups()[:4])
        t = ((h * 60 + mi) * 60 + s) * 1000 + ms
        if 'overlay first draw' in m.group(5):
            start = t
        if start is not None:
            out.append((t - start, m.group(5)))
    return out


def show():
    sh(f'am start -n {PKG}/{JAVA}.EntryActivity')


say('Android', sh('getprop ro.build.version.release'), sh('getprop ro.build.version.sdk_full') or sh('getprop ro.build.version.sdk'))
# A quarter of the pixels, or the emulator needs a quarter of a second for each frame.
sh('wm size 624x986')
sh('wm density 210')
time.sleep(4)
prefs(**BASE, **DONE)
show()
time.sleep(15)
home()

# How the keyboard comes: as asked for, reported as there before it slides in, and reported, taken back and slid in.
WAYS = {0: 'as it comes', 1: 'reported first', 2: 'reported and taken back first'}
for way, called in WAYS.items():
    for bottom in (True, False):
        name = f"keyboard {called}, box at the {'bottom' if bottom else 'top'}"
        prefs(**BASE, **DONE, bar_bottom=bottom, test_ime=way)
        for _ in range(2):  # so that it knows how tall the keyboard is
            show()
            time.sleep(5)
            key(4)
            time.sleep(1)
        wrong, late, steps = [], 0, []
        for i in range(6):
            clear_log()
            show()
            time.sleep(3)
            up = keyboard_up()
            seen = moments()
            at = [tuple(map(int, m.groups())) for _, w in seen for m in [re.match(r'frame: (\d+) ms, card (-?\d+)\.\.(-?\d+)', w)] if m]
            slides = [(ms, w[7:]) for ms, w in seen if w.startswith('slide:')]
            # The edge next to the search box: it drops in over 38 pixels and then doesn't move any more.
            edge = [b if bottom else t for _, t, b in at]
            off = max((abs(e - edge[-1]) for e in edge), default=999)
            told = next((ms for ms, w in seen if 'keyboard reported' in w), None)
            slid = next((ms for ms, w in seen if 'keyboard slides' in w and ms >= (told or 0)), None)
            if any('no keyboard came' in w for _, w in seen) or way == 1 and (told is None or slid is None or slid - told > 380):
                late += 1  # the emulator took longer than the app waits, and then the card may well move
            elif off > 40 or slides:
                wrong.append(i + 1)
            # How much of its unfolding one frame shows at most, however late that frame is. After half a second it hurries.
            heights = [(ms, b - t) for ms, t, b in at]
            whole = max(1, heights[-1][1] - heights[0][1]) if heights else 1
            step = max((100 * (h2 - h1) // whole for (_, h1), (ms, h2) in zip(heights, heights[1:]) if ms - heights[0][0] < 550), default=0)
            steps.append(step)
            say(f'{name}, opening {i + 1}: {len(at)} frames, up to {off} px off, at most {step}% at once, {len(slides)} steps of a slide {slides[:2]} {slides[-1:]}, keyboard {up}')
            if off > 40:
                say('   ', at)
            key(4)
            time.sleep(0.6 + 0.3 * (i % 3))
        expect(f'{name}: the card stays in its place while the keyboard comes up', not wrong and late < 4,
               (f'moving in openings {wrong} ' if wrong else '') + (f'{late} times the keyboard came too late to tell' if late else ''))
        expect(f'{name}: it unfolds without a jump', max(steps) <= 30, f'{steps} %')

for way in (0, 1):
    prefs(**BASE, **DONE, bar_bottom=True, test_ime=way)
    show()
    time.sleep(6)
    key(4)
    time.sleep(2)
    r = record(8)
    time.sleep(2.5)
    show()
    time.sleep(2.5)
    key(4)
    film(f'80-film-{way}', r, most=36)
report(PKG)
