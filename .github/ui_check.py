#!/usr/bin/env python3
"""Goes through the app on an emulator and writes down what happens: what the panel composed for each query, whether
hand-offs, replies and the assistant work, crashes, and screenshots. Run by .github/workflows/ui-check.yml.
"""
from phone import *
import os

set_up()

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
expect('soft keyboard is up', until(keyboard_up))
clear_log()
query('chrome')
time.sleep(4)
if not panel_open():
    say(app_log()[-6000:])
expect('opening it again while open keeps it open', panel_open())
expect('and the keyboard', until(keyboard_up))
for x in (112, 228):  # the keyboard's own hide button: where it is depends on the Android version
    if keyboard_up():
        sh(f'input tap {x} 1910')
        time.sleep(2)
expect("the keyboard's hide button hides only the keyboard", until(lambda: not keyboard_up()) and panel_open())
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

# A link that was copied is offered first, anything else isn't.
for text, offered in (('https://www.example.org/page', True), ('a word', False)):
    sh(f"am broadcast -n {AGENT}/.AgentReceiver -a ql.testagent.CLIP --es text '{text}'")
    sh(f'am start -n {PKG}/{JAVA}.EntryActivity')
    time.sleep(4)
    expect(f'copied “{text}”: {"offered" if offered else "not offered"}', ('example.org' in rows()) == offered, rows()[:300])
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
tap('Muse' if find('Muse') else 'Chrome', hold=True)  # which apps there are depends on the Android version
shot('23-menu-app', 1.5)
key(4)
time.sleep(1)
expect('back closes only the menu', panel_open())
query('weather tomorrow')
time.sleep(3)
tap(next((t for t, _, _ in nodes() if t.startswith('weather tomorrow ')), 'Chrome'), hold=True)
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
    service(f'{PKG}/{JAVA}.shortcut.AutoSendService')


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
expect('reply sent from the notification', 'reply: yes please' in agent_log().lower(), agent_log().strip()[-200:])

def assistant():
    """What there is to say when it doesn't work."""
    system = subprocess.run(['adb', 'logcat', '-d'], capture_output=True, text=True, errors='replace').stdout
    return (' | ' + ' / '.join(l[6:18] + ' ' + l.split(': ', 1)[1] for l in app_log().splitlines() if 'assistant' in l or 'overlay' in l)[-700:]
            + ' | allowed: ' + sh('settings get secure assist_screenshot_enabled') + ' ' + sh('settings get secure assist_structure_enabled')
            + ' | ' + ' '.join(sh(f'appops get {PKG}').split())[:700]
            + ' | ' + ' / '.join(l[6:260] for l in system.splitlines() if re.search(r'AssistData|VoiceInteraction|assist.*creenshot|requestAssist', l))[-1500:])


# The full assistant: opens from the button, sees the screen, reads shortcuts.
home()
say(sh(f'cmd role add-role-holder android.app.role.ASSISTANT {PKG}'))
time.sleep(4)
vis = sh('settings get secure voice_interaction_service')
expect('selectable as the full digital assistant', PKG in vis, vis)


def share_screen(on):
    """As in the settings of the assistant app. Android 17 starts out with it off."""
    for what in ('screenshot', 'structure'):
        sh(f'settings put secure assist_{what}_enabled {int(on)}')


share_screen(False)
opened = []
for _ in range(3):
    key(219)
    time.sleep(4)
    opened.append(panel_open())
    key(4)
    time.sleep(1.5)
expect('the assistant button opens the panel every time, also without a picture of the screen', all(opened), str(opened) + assistant())
share_screen(True)
clear_log()
key(219)
time.sleep(5)
expect('assistant button opens the panel', panel_open())
expect('it can ask about the screen', 'This screen' in rows(), rows()[:300] + assistant())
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
share_screen(True)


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
for _ in range(3):  # the picture of the screen can take a busy emulator longer than anybody would wait
    home()
    key(219)
    time.sleep(6)
    s = seen()
    if 'This screen' in s:
        break
expect('release build is a full assistant', 'This screen' in s, ' / '.join(sorted(s))[:400] + assistant())
tap('Muse', hold=True)
time.sleep(1.5)
shot('71-release-assistant', 0.5, log=False)
s = release_link('quicklaunch://settings', 5)
expect('release build opens settings', {'Quick Launch', 'Setup'} <= s, ' / '.join(sorted(s))[:400])
shot('72-release-settings', 0.5, log=False)
flush_shots()

# ---- Report ------------------------------------------------------------------------------------

report(RELEASE)
