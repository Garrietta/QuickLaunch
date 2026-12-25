"""The stand-in for One UI Home (.github/testhome) and what it and the app report, for the checks of Samsung's Finder
button.
"""
from phone import *

ONE_UI_HOME = 'com.sec.android.app.launcher'
FINDER = f'{JAVA}.finder.FinderService'
WIDE = ('bar', 'split', 'drawnbar')


def install_home():
    r = subprocess.run(['adb', 'install', '-r', '-g', '.github/testhome/build/outputs/apk/debug/testhome-debug.apk'], capture_output=True, text=True)
    say('stand-in One UI Home', r.stdout.strip()[-80:], r.stderr.strip()[-300:])
    say(sh(f'cmd package set-home-activity {ONE_UI_HOME}/ql.testhome.Launcher'))
    home()


def style(s, scale=1.0):
    """Another kind of Home screen, and how large."""
    sh(f'am start -n {ONE_UI_HOME}/ql.testhome.Launcher --es style {s} --ef scale {scale}')
    time.sleep(3)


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
    """The logs of the stand-in, the test agent and the app, in order: (milliseconds of the day, what)."""
    text = subprocess.run(['adb', 'logcat', '-d', '-s', 'QLHOME:I', 'QLAGENT:I', 'QL:D'], capture_output=True, text=True, errors='replace').stdout
    out = []
    for l in text.splitlines():
        m = re.match(r'\d\d-\d\d (\d\d):(\d\d):(\d\d)\.(\d\d\d) .*? (QL\w*)\s*: (.*)', l)
        if m:
            h, mi, s, ms = map(int, m.groups()[:4])
            out.append((((h * 60 + mi) * 60 + s) * 1000 + ms, m.group(6)))
    return sorted(out, key=lambda x: x[0])


def between(first, then):
    """Milliseconds from one thing in the log to the next that comes after it, None if they weren't there."""
    seen = moments()
    a = next((t for t, w in seen if first in w), None)
    b = next((t for t, w in seen if a is not None and t >= a and then in w), None)
    return b - a if b is not None else None
