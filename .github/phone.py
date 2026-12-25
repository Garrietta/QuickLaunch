"""Driving an emulator the size of a folded Galaxy Z Fold 8 with Quick Launch on it, for the checks next to this
file. Everything a reviewer needs ends up in the job log, the screenshots as base64 JPEGs
(python3 .github/log_shots.py <log> <dir> turns them back into files).
"""
import base64, io, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from PIL import Image

PKG = 'com.garrietta.quicklaunch.debug'
JAVA = 'com.ahmedgeek.quicklaunch'
AGENT = 'ql.testagent'
shots = []
failures = []


def sh(cmd, check=False):
    r = subprocess.run(['adb', 'shell', cmd], capture_output=True, text=True, errors='replace')
    if check and r.returncode:
        print('!!', cmd, r.stderr.strip())
    return r.stdout.strip()


def say(*a):
    print(*a, flush=True)


def expect(what, ok, detail=''):
    say(('PASS ' if ok else 'FAIL ') + what + (('  ' + detail) if detail else ''))
    if not ok:
        failures.append(what)


def rows():
    return sh(f'run-as {PKG} cat cache/rows.txt')


def screen():
    raw = subprocess.run(['adb', 'exec-out', 'screencap', '-p'], capture_output=True).stdout
    return Image.open(io.BytesIO(raw)).convert('RGB')


def shot(name, wait=2.5, log=True, full=False):
    time.sleep(wait)
    try:
        im = screen()
    except Exception as e:
        say('!! no screenshot', name, e)
        return
    if full:
        emit(name, im, 1.0, 88)
    else:
        shots.append((name, im))
    if log:
        say(f'=== UI {name}')
        say(rows())


def emit(name, im, scale, quality):
    if scale != 1.0:
        im = im.resize((int(im.width * scale), int(im.height * scale)), Image.LANCZOS)
    buf = io.BytesIO()
    im.save(buf, 'JPEG', quality=quality)
    data = base64.b64encode(buf.getvalue()).decode()
    say(f'=== IMG {name}')
    for i in range(0, len(data), 1000):
        print(data[i:i + 1000])
    say('=== END')


def flush_shots():
    """Three screenshots side by side per image."""
    while shots:
        batch = [shots.pop(0) for _ in range(min(3, len(shots)))]
        h = max(im.height for _, im in batch)
        sheet = Image.new('RGB', (sum(im.width for _, im in batch) + 24 * (len(batch) - 1), h), 'white')
        x = 0
        for _, im in batch:
            sheet.paste(im, (x, 0))
            x += im.width + 24
        emit('+'.join(n for n, _ in batch), sheet, 0.5, 74)


def key(*codes):
    for c in codes:
        sh(f'input keyevent {c}')


def quote(s):
    return s.replace('%', '%25').replace(' ', '%20').replace('&', '%26').replace("'", '%27')


def type_text(text):
    """In short pieces: all events of one call carry the time it began, and Android drops them after ten seconds."""
    words = text.split(' ')
    for i in range(0, len(words), 5):
        piece = ' '.join(words[i:i + 5]) + (' ' if i + 5 < len(words) else '')
        sh("input text '" + piece.replace(' ', '%s') + "'")


def frames(what):
    """Median milliseconds per frame: what our main thread does, and the rest (here a software GPU)."""
    text, cols, main, rest = sh(f'dumpsys gfxinfo {PKG} framestats'), None, [], []
    for l in text.splitlines():
        if l.startswith('Flags,'):
            cols = {n: i for i, n in enumerate(l.strip(',').split(','))}
        elif cols and re.match(r'^0,\d', l):
            v = [int(x) for x in l.strip(',').split(',')]
            at = lambda n: v[cols[n]]
            main.append((at('SyncQueued') - at('HandleInputStart')) / 1e6)
            rest.append((at('FrameCompleted') - at('SyncQueued')) / 1e6)
    if main:
        mid = lambda x: sorted(x)[len(x) // 2]
        say(f'{what}: {len(main)} frames, main thread {mid(main):.1f} ms, rendering {mid(rest):.1f} ms')


def link(uri):
    sh(f"am start -a android.intent.action.VIEW -d '{uri}' {PKG}")


def query(q):
    link('quicklaunch://search?q=' + quote(q))


def prefs(**values):
    """Writes the settings file while the app is stopped."""
    out = ['<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map>']
    for k, v in values.items():
        if isinstance(v, bool):
            out.append(f'<boolean name="{k}" value="{str(v).lower()}" />')
        elif isinstance(v, int):
            out.append(f'<int name="{k}" value="{v}" />')
        elif isinstance(v, (set, list)):
            out.append(f'<set name="{k}">' + ''.join(f'<string>{x}</string>' for x in v) + '</set>')
        else:
            out.append(f'<string name="{k}">{v}</string>')
    out.append('</map>')
    with open('/tmp/settings.xml', 'w') as f:
        f.write(''.join(out))
    sh(f'am force-stop {PKG}')
    subprocess.run(['adb', 'push', '/tmp/settings.xml', '/data/local/tmp/settings.xml'], capture_output=True)
    sh('chmod 644 /data/local/tmp/settings.xml')
    sh(f'run-as {PKG} mkdir -p shared_prefs')
    sh(f'run-as {PKG} cp /data/local/tmp/settings.xml shared_prefs/settings.xml', check=True)
    sh(f'am force-stop {PKG}')  # Android starts its assistant again at once, perhaps before the file was there


def history(*searches):
    """Past searches, newest first, written while the app is stopped."""
    now = int(time.time() * 1000)
    lines = [f'Q\t{len(searches) - i}\t{now - i * 3600000}\t{q}\t' for i, q in enumerate(searches)]
    with open('/tmp/history.tsv', 'w') as f:
        f.write('\n'.join(lines))
    sh(f'am force-stop {PKG}')
    subprocess.run(['adb', 'push', '/tmp/history.tsv', '/data/local/tmp/history.tsv'], capture_output=True)
    sh('chmod 644 /data/local/tmp/history.tsv')
    sh(f'run-as {PKG} cp /data/local/tmp/history.tsv files/history.tsv', check=True)


def nodes():
    sh('uiautomator dump /sdcard/ui.xml')
    text = sh('cat /sdcard/ui.xml')
    try:
        root = ET.fromstring(text[text.index('<?xml'):] if '<?xml' in text else text)
    except Exception:
        return []
    out = []
    for n in root.iter('node'):
        m = re.match(r'\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]', n.get('bounds', ''))
        if m:
            out.append((n.get('text', ''), n.get('content-desc', ''), tuple(map(int, m.groups()))))
    return out


def gap():
    """Pixels between the bottom of the card and the top of the keyboard, or what is missing to tell."""
    ime = [l for l in sh('dumpsys window').splitlines() if 'ime' in l and ('type=ime' in l or 'mType=ime' in l)]
    tops = [int(m.group(1)) for l in ime for m in [re.search(r'rame=\[-?\d+,(-?\d+)\]\[-?\d+,-?\d+\] m?[vV]isible=true', l)] if m]
    sh('uiautomator dump /sdcard/ui.xml')
    xml = sh('cat /sdcard/ui.xml')
    card = re.search(r'resource-id="[^"]*:id/content"[^>]*package="' + re.escape(PKG) + r'"[^>]*bounds="\[-?\d+,(-?\d+)\]\[-?\d+,(-?\d+)\]"', xml)
    if not tops:
        return 'no keyboard: ' + ' | '.join(l.strip()[:150] for l in ime[:3])
    if not card:
        return 'no card: ' + ' '.join(sorted(set(re.findall(r'resource-id="([^"]+)"', xml))))[:300]
    return max(tops) - int(card.group(2))


def clear_of_keyboard(what):
    """The card has to end above the keyboard once things have settled, on however slow an emulator."""
    seen = []
    for _ in range(8):
        g = gap()
        seen.append(g)
        if isinstance(g, int) and g >= 15:
            break
        time.sleep(2)
    expect(f'the card ends above the keyboard, {what}', isinstance(seen[-1], int) and seen[-1] >= 15, str(seen)[:900])


def find(label):
    for text, desc, b in nodes():
        if label in (text, desc):
            return (b[0] + b[2]) // 2, (b[1] + b[3]) // 2
    return None


def tap(label, hold=False):
    at = find(label)
    if at is None:
        say('!! not on screen:', label, '|', ' / '.join(sorted({t or d for t, d, _ in nodes() if t or d}))[:600])
        return False
    x, y = at
    sh(f'input swipe {x} {y} {x} {y} 800' if hold else f'input tap {x} {y}')
    return True


def agent_log():
    return subprocess.run(['adb', 'logcat', '-d', '-s', 'QLAGENT:I'], capture_output=True, text=True, errors='replace').stdout


def clear_log():
    subprocess.run(['adb', 'logcat', '-c'])


def night(on):
    sh('cmd uimode night ' + ('yes' if on else 'no'))
    time.sleep(2)


def home():
    key(3)
    time.sleep(1.2)


def wait_for(text, seconds=30):
    """Until the panel's rows mention [text]: the emulator's keyboard takes its time with typed text."""
    end = time.time() + seconds
    while time.time() < end:
        if text in rows():
            return True
        time.sleep(0.5)
    return False


def until(met, seconds=20):
    """The emulator is slow at times, so wait for things rather than for a while."""
    end = time.time() + seconds
    while not met() and time.time() < end:
        time.sleep(0.7)
    return met()


def keyboard_up():
    return 'mInputShown=true' in sh('dumpsys input_method')


def app_log():
    return subprocess.run(['adb', 'logcat', '-d', '-s', 'QL:D'], capture_output=True, text=True, errors='replace').stdout


def first():
    """The first result in the panel."""
    for l in rows().splitlines()[1:]:
        if l.startswith('    '):
            return re.split(r' — | \(| \{', l.strip())[0]
        if '] ' in l:
            return l.split('] ')[1].split(' | ')[0]
    return ''


def service(name, on=True):
    """Turns an accessibility service of the app on or off. Force-stopping the app turns it off as well."""
    sh("settings put secure enabled_accessibility_services ''")
    if on:
        time.sleep(0.5)
        sh(f'settings put secure enabled_accessibility_services {name}')
        sh('settings put secure accessibility_enabled 1')
    time.sleep(3)


def panel_open():
    return 'QuickLaunch' in '\n'.join(l for l in sh('dumpsys window windows').splitlines() if 'Window #' in l)


# ---- Set-up ------------------------------------------------------------------------------------

# test_touch: the emulator claims to have a keyboard; behave as on a phone without one.
BASE = dict(assistant_names=['Muse', 'Droid'], assistant_packages=['com.google.android.apps.messaging'], test_touch=1)
DONE = dict(setup_dismissed=['overlay', 'notifications', 'contacts', 'usage', 'assistant'])


def set_up():
    """The app and the stand-in chat app installed and allowed what they need, a contact, two notifications, a wallpaper."""
    for apk in ('app/build/outputs/apk/debug/app-debug.apk', '.github/testagent/build/outputs/apk/debug/testagent-debug.apk'):
        r = subprocess.run(['adb', 'install', '-r', '-g', apk], capture_output=True, text=True)
        say(apk, r.stdout.strip()[-80:], r.stderr.strip()[-300:])
    sh('wm size 1248x1972')
    sh('wm density 420')
    sh(f'appops set {PKG} SYSTEM_ALERT_WINDOW allow')
    sh(f'cmd notification allow_listener {PKG}/{JAVA}.notify.NotificationListener')
    sh(f'pm grant {PKG} android.permission.READ_CONTACTS')
    sh('setprop log.tag.QL DEBUG')
    sh('settings put global hide_error_dialogs 1')  # a busy emulator likes to say that something isn't responding
    sh(f'am broadcast -n {AGENT}/.AgentReceiver -a ql.testagent.WALLPAPER')
    # A person and two notifications to find.
    sh('content insert --uri content://com.android.contacts/raw_contacts --bind account_name:n: --bind account_type:n:')
    raw = re.findall(r'_id=(\d+)', sh('content query --uri content://com.android.contacts/raw_contacts --projection _id'))[-1]
    data = 'content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:' + raw
    sh(f'{data} --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:Mom')
    sh(f'{data} --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:5551234567 --bind data2:i:2')
    sh('cmd notification post -S bigtext -t Mom momtag "Running late, see you at 7"')
    sh(f'am broadcast -n {AGENT}/.AgentReceiver')
    sh('settings put global animator_duration_scale 1')  # with the opening animation, as on a phone
    night(True)
    home()
    time.sleep(6)


def report(*packages):
    """Crashes of these packages and the app's own warnings; ends the check, with an error if anything failed."""
    flush_shots()
    crash = subprocess.run(['adb', 'logcat', '-d', '-b', 'crash'], capture_output=True, text=True, errors='replace').stdout
    say('=== CRASHES')
    say(crash.strip() or 'none')
    if any(p in crash for p in packages):
        failures.append('crash')
    say('=== WARNINGS')
    log = subprocess.run(['adb', 'logcat', '-d', '-s', 'QL:W', 'AndroidRuntime:E'], capture_output=True, text=True, errors='replace').stdout
    say(log.strip()[-4000:])
    say('=== RESULT', 'ok' if not failures else 'FAILED: ' + '; '.join(failures))
    sys.exit(1 if failures else 0)
