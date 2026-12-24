#!/usr/bin/env python3
"""Drives the app on an emulator the size of a folded Galaxy Z Fold 8 and writes down what happens.

Run by .github/workflows/ui-check.yml. Everything a reviewer needs ends up in the job log: what the panel
composed for each query, whether hand-offs, replies and the assistant worked, crashes, and the screenshots
themselves as base64 JPEGs (python3 .github/log_shots.py <log> <dir> turns them back into files).
"""
import base64, io, os, re, subprocess, sys, time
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


def panel_open():
    return 'QuickLaunch' in '\n'.join(l for l in sh('dumpsys window windows').splitlines() if 'Window #' in l)


# ---- Set-up ------------------------------------------------------------------------------------

# test_touch: the emulator claims to have a keyboard; behave as on a phone without one.
BASE = dict(assistant_names=['Muse', 'Droid'], assistant_packages=['com.google.android.apps.messaging'], test_touch=1)
DONE = dict(setup_dismissed=['overlay', 'notifications', 'contacts', 'usage', 'assistant'])

for apk in ('app/build/outputs/apk/debug/app-debug.apk', '.github/testagent/build/outputs/apk/debug/testagent-debug.apk'):
    r = subprocess.run(['adb', 'install', '-r', '-g', apk], capture_output=True, text=True)
    say(apk, r.stdout.strip()[-80:], r.stderr.strip()[-300:])
sh('wm size 1248x1972')
sh('wm density 420')
sh(f'appops set {PKG} SYSTEM_ALERT_WINDOW allow')
sh(f'cmd notification allow_listener {PKG}/{JAVA}.notify.NotificationListener')
sh(f'pm grant {PKG} android.permission.READ_CONTACTS')
sh('setprop log.tag.QL DEBUG')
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

# ---- Dark --------------------------------------------------------------------------------------

prefs(**BASE)
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
time.sleep(15)  # the emulator is still busy starting up
home()
prefs(**BASE)
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
shot('01-empty-first-run', 8)
prefs(**BASE, **DONE)
clear_log()
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
shot('02-empty', 6)
say('\n'.join(l for l in app_log().splitlines() if 'overlay' in l or 'took' in l or 'composed' in l)[:3000])
expect('soft keyboard is up', keyboard_up())
clear_log()
query('chrome')
time.sleep(4)
if not panel_open():
    say(app_log()[-6000:])
expect('opening it again while open keeps it open', panel_open())
expect('and the keyboard', keyboard_up())
sh('input tap 112 1910')  # the keyboard's own hide button
time.sleep(2)
expect("the keyboard's hide button hides only the keyboard", panel_open() and not keyboard_up())
for name, q, wait in (
    ('03-youtube', 'youtube', 4), ('04-muse', 'muse', 3), ('05-m', 'm', 3),
    ('06-weather', 'weather tomorrow', 4), ('07-taylor', 'taylor swift', 4), ('08-wifi', 'wifi', 3),
    ('09-miles', '5 miles in km', 3), ('10-usd', '100 usd to eur', 4), ('11-tokyo', 'time in tokyo', 3),
    ('12-mom', 'mom', 3), ('13-text-mom', 'text mom running late', 3), ('14-typo', 'calender', 4),
    ('15-event', 'event lunch with sam tomorrow 1pm', 2.5), ('16-ask', 'ask', 2.5), ('17-flashlight', 'flashlight', 2.5),
):
    query(q)
    shot(name, wait)
flush_shots()
for q, want in (
    ('youtube', 'YouTube'), ('phone', 'Phone'), ('message', 'Send a message'), ('call', 'Call someone'), ('spelling', 'spelling'),
    ('calender', 'Calendar'), ('15% of 80', '12'), ('mom', 'Mom'), ('?!', '?!'), ('timer 10 min', 'Start a 10 min timer'),
):
    query(q)
    time.sleep(2)
    got = first()
    expect(f"'{q}' leads with {want}", got == want, '' if got == want else got)
times = [tuple(map(int, m)) for m in re.findall(r"composed '.*' in (\d+) us, bound in (\d+) us", app_log())]
if times:
    total = sorted(a + b for a, b in times)
    say(f'{len(times)} updates of the results: median {total[len(total) // 2] / 1000:.1f} ms, slowest {total[-1] / 1000:.1f} ms;'
        f' composing median {sorted(a for a, _ in times)[len(times) // 2] / 1000:.1f} ms')

# The opening, stopped along the way, and then for real with the app already running.
for bottom in (False, True):
    for ms in (0, 50, 75, 100, 150, 300) if not bottom else (50, 75, 150):
        prefs(**BASE, **DONE, test_open=ms, backdrop='CLEAR', bar_bottom=bottom)
        sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
        shot(f'80-opening{"-up" if bottom else ""}-{ms:03}', 7, log=False)
        home()
flush_shots()
prefs(**BASE, **DONE)
for again in range(3):
    sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
    time.sleep(4)
    if again < 2:
        home()
        sh(f'dumpsys gfxinfo {PKG} reset')
frames('opening')
shot('81-opened', 0.5, log=False)
home()

# Room above a taller keyboard, with some history.
home()
prefs(**BASE, **DONE)
history('best tacos in des moines', 'fold 8 cases', 'nx redux')
sh('wm size 1248x1813')
time.sleep(4)
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
clear_of_keyboard('at a size it has not seen before')
shot('18-taller-keyboard', 1)
home()
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
time.sleep(3)
clear_of_keyboard('the second time')
query('youtube')
shot('19-taller-keyboard-youtube', 4)
query('fold')
shot('19-history', 4)
home()
sh('wm size 1248x1972')
time.sleep(3)
flush_shots()

# Typing into the search box itself, suggestions and all.
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
time.sleep(4)
sh(f'dumpsys gfxinfo {PKG} reset')
type_text('best tacos near me open now')
expect('typed search arrives whole', wait_for("'best tacos near me open now'"))
time.sleep(2)
frames('typing a search')
expect('live suggestions are there', '{Edit in search box}' in rows(), rows()[:300])
home()

# Action mode, a long prompt, and the long-press menu.
query('muse')
time.sleep(2.5)
tap('Ask Muse')
shot('20-prompt-empty', 3)
LONG = 'plan a three day trip to Maine with two kids and a dog, with one rainy day in reserve and nothing over two hours in the car'
sh(f'dumpsys gfxinfo {PKG} reset')
began = time.time()
type_text(LONG)
whole = wait_for('hours in the car', 20)
say(f'typing took {time.time() - began:.1f} s')
frames('typing a prompt')
expect('a long prompt arrives whole', whole, rows()[:200])
shot('21-prompt-long', 1)
key(4)
time.sleep(1.5)
expect('back in a prompt first puts the keyboard away', panel_open() and not keyboard_up() and 'hours in the car' in rows())
shot('22-prompt-keyboard-down', 0.5)
key(4)
time.sleep(2)
expect('then leaves the prompt but not the panel', panel_open() and ' in Ask' not in rows())
key(4)
time.sleep(1.5)
expect('back closes the panel, keyboard or not', not panel_open())
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
time.sleep(3)
tap('Muse', hold=True)
shot('23-menu-app', 1.5)
key(4)
time.sleep(1)
expect('back closes only the menu', panel_open())
query('weather tomorrow')
time.sleep(3)
tap('weather tomorrow new york', hold=True) or tap('Chrome', hold=True)
shot('24-menu-search', 1.5)
query('taylor swift')
time.sleep(4)
sh('input swipe 600 850 600 450 250')
shot('25-scrolled', 2)
home()
time.sleep(1)
expect('home closes the panel', not panel_open())
flush_shots()

# ---- Things that have to work ------------------------------------------------------------------

def auto_send(**extra):
    """Force-stopping an app turns its accessibility service off, so settings first, then the service."""
    prefs(**BASE, **DONE, **extra)
    sh("settings put secure enabled_accessibility_services ''")
    sh(f'settings put secure enabled_accessibility_services {PKG}/{JAVA}.shortcut.AutoSendService')
    sh('settings put secure accessibility_enabled 1')
    time.sleep(3)


auto_send(auto_send_prompts=True)
clear_log()
link('quicklaunch://ask?to=muse&q=' + quote('plan my week'))
time.sleep(3)
key(66)
time.sleep(6)
log = agent_log()
expect('prompt handed to the AI app', 'opened with android.intent.action.SEND type=text/plain' in log)
expect('prompt sent right away', 'SENT: plan my week' in log, log.strip()[-200:])
shot('30-sent', 0.5, log=False)

home()
clear_log()
query('muse')
time.sleep(3)
expect('notification under its app with a reply button', '{Reply}' in rows())
expect("the app's own shortcuts without special access", 'New chat' in rows())
tap('Reply')
time.sleep(4)
type_text('yes please')
wait_for('yes please')
shot('31-reply', 0.5)
key(66)
time.sleep(3)
expect('reply sent from the notification', 'REPLY: yes please' in agent_log(), agent_log().strip()[-200:])

# The full assistant: opens from the button, sees the screen, reads shortcuts.
home()
say(sh(f'cmd role add-role-holder android.app.role.ASSISTANT {PKG}'))
time.sleep(4)
vis = sh('settings get secure voice_interaction_service')
expect('selectable as the full digital assistant', PKG in vis, vis)
clear_log()
key(219)
time.sleep(5)
expect('assistant button opens the panel', panel_open())
expect('it can ask about the screen', 'This screen' in rows(), rows()[:300])
shot('32-assistant', 0.5)
at = find('Muse')
chips = [b for t, d, b in nodes() if t == 'Muse']
say('Muse at', chips)
if chips:
    b = min(chips, key=lambda b: b[1])
    sh(f'input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}')
    time.sleep(4)
    type_text('what is this')
    wait_for('what is this')
    shot('33-screen-question', 0.5)
    key(66)
    time.sleep(6)
    log = agent_log()
    expect('picture of the screen handed over', 'PICTURE: ' in log and 'FAILED' not in log, log.strip()[-300:])
    expect('question sent with it', 'SENT: what is this' in log)
    shot('34-screen-sent', 0.5, log=False)
home()
query('muse')
shot('35-shortcuts-from-system', 3)
flush_shots()

# Google Messages, as before.
home()
auto_send(auto_send_messages=True)
clear_log()
query('text mom hello from quick launch')
time.sleep(3)
key(66)
time.sleep(2)
key(66)
time.sleep(12)
log = subprocess.run(['adb', 'logcat', '-d', '-s', 'QL:I'], capture_output=True, text=True, errors='replace').stdout
expect('message sent through Google Messages', 'pressed Send in com.google.android.apps.messaging' in log, '\n'.join(log.splitlines()[-4:]))
shot('36-messages', 0.5, log=False)
home()

# ---- Settings, light, other shapes -------------------------------------------------------------

def settings_shots(prefix):
    sh(f'am start -n {PKG}/{JAVA}.settings.SettingsActivity')
    shot(prefix + '-1', 4, log=False)
    for i in (2, 3, 4, 5):
        sh('input swipe 620 1700 620 420 700')
        shot(f'{prefix}-{i}', 1.6, log=False)
    key(4)
    home()


prefs(**BASE, **DONE, backdrop='SOFT')
query('youtube')
shot('37-dark-soft-youtube', 5)
query('weather tomorrow')
shot('38-dark-soft-weather', 4)
home()
prefs(**BASE, **DONE)
settings_shots('40-settings-dark')
sh(f'appops set {PKG} GET_USAGE_STATS allow')  # from here on apps are ordered by use
night(False)
home()
prefs(**BASE, **DONE, backdrop='SOFT')
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
shot('50-light-empty', 6)
query('youtube')
shot('51-light-youtube', 4)
query('weather tomorrow')
shot('52-light-weather', 4)
query('chrome')
time.sleep(3)
tap('Chrome', hold=True)
shot('53-light-menu', 1.5)
key(4)
home()
settings_shots('54-settings-light')
prefs(**BASE, **DONE, bar_bottom=True)
query('youtube')
shot('60-bar-at-bottom', 4)
prefs(**{**BASE, 'test_touch': 0}, **DONE)
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
shot('60-physical-keyboard', 9)
prefs(**BASE, **DONE)
sh('wm size 2124x2200')
time.sleep(4)
sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
clear_of_keyboard('unfolded')
shot('61-unfolded', 3)
query('youtube')
shot('62-unfolded-youtube', 4)
sh('wm size 1248x1972')
time.sleep(3)
flush_shots()

# The panel's text and icons over plain black and plain white, to see them on real glass afterwards.
if os.environ.get('MATTE'):
    for dark in (True, False):
        night(dark)
        for name, fill in (('black', -0x1000000), ('white', -1)):
            prefs(**BASE, **DONE, test_fill=fill)
            home()
            tag = ('dark' if dark else 'light') + '-' + name
            sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
            shot(f'matte-empty-{tag}', 6, log=False, full=True)
            query('youtube')
            shot(f'matte-youtube-{tag}', 5, log=False, full=True)
            query('weather tomorrow')
            shot(f'matte-weather-{tag}', 5, log=False, full=True)
            home()

# ---- The shrunk release build, which is what gets installed on a phone ----------------------------

RELEASE = 'com.garrietta.quicklaunch'
night(True)
home()
sh(f'cmd role remove-role-holder android.app.role.ASSISTANT {PKG}')
r = subprocess.run(['adb', 'install', '-r', '-g', 'app/build/outputs/apk/release/app-release.apk'], capture_output=True, text=True)
say('release build', r.stdout.strip()[-80:], r.stderr.strip()[-300:])
sh(f'appops set {RELEASE} SYSTEM_ALERT_WINDOW allow')
sh(f'cmd notification allow_listener {RELEASE}/{JAVA}.notify.NotificationListener')
sh(f'cmd role add-role-holder android.app.role.ASSISTANT {RELEASE}')
time.sleep(4)


def seen():
    return {t or d for t, d, _ in nodes() if t or d}


def release_link(uri, wait):
    sh(f"am start -a android.intent.action.VIEW -d '{uri}' {RELEASE}")
    time.sleep(wait)
    return seen()


s = release_link('quicklaunch://search?q=youtube', 10)
expect('release build searches', {'YouTube', 'youtube.com', 'Search Google'} <= s, ' / '.join(sorted(s))[:400])
shot('70-release-youtube', 0.5, log=False)
s = release_link('quicklaunch://search?q=5%20miles%20in%20km', 5)
expect('release build answers', '8.05 km' in s, ' / '.join(sorted(s))[:400])
clear_log()
release_link('quicklaunch://ask?to=muse&q=hello', 3)
key(66)
time.sleep(4)
expect('release build hands prompts over', 'opened with android.intent.action.SEND' in agent_log(), agent_log().strip()[-200:])
home()
key(219)
time.sleep(5)
s = seen()
expect('release build is a full assistant', 'This screen' in s, ' / '.join(sorted(s))[:400])
tap('Muse', hold=True)
time.sleep(1.5)
shot('71-release-assistant', 0.5, log=False)
s = release_link('quicklaunch://settings', 5)
expect('release build opens settings', {'Quick Launch', 'Setup'} <= s, ' / '.join(sorted(s))[:400])
shot('72-release-settings', 0.5, log=False)
flush_shots()

# ---- Report ------------------------------------------------------------------------------------

crash = subprocess.run(['adb', 'logcat', '-d', '-b', 'crash'], capture_output=True, text=True, errors='replace').stdout
say('=== CRASHES')
say(crash.strip() or 'none')
if RELEASE in crash:
    failures.append('crash')
say('=== WARNINGS')
log = subprocess.run(['adb', 'logcat', '-d', '-s', 'QL:W', 'AndroidRuntime:E'], capture_output=True, text=True, errors='replace').stdout
say(log.strip()[-4000:])
say('=== RESULT', 'ok' if not failures else 'FAILED: ' + '; '.join(failures))
sys.exit(1 if failures else 0)
