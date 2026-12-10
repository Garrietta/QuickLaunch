#!/bin/bash
# Smoke test on an emulator: install, grant, then screenshot the panel for a set of queries.
# Run by .github/workflows/ui-check.yml inside android-emulator-runner.
set -x
PKG=com.garrietta.quicklaunch.debug
ENTRY=$PKG/com.ahmedgeek.quicklaunch.EntryActivity
mkdir -p shots
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener $PKG/com.ahmedgeek.quicklaunch.notify.NotificationListener
adb shell pm grant $PKG android.permission.READ_CONTACTS
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell setprop log.tag.QL DEBUG

# A contact and a notification to find.
adb shell content insert --uri content://com.android.contacts/raw_contacts --bind account_name:n: --bind account_type:n:
RAW=$(adb shell content query --uri content://com.android.contacts/raw_contacts --projection _id | tail -1 | sed -E 's/.*_id=([0-9]+).*/\1/' | tr -d '\r')
adb shell content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RAW --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:Mom
adb shell content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$RAW --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:5551234567 --bind data2:i:2
adb shell cmd notification post -S bigtext -t Mom momtag "Running_late,_see_you_at_7"
adb shell input keyevent 3
sleep 3

open_q() {
  adb shell am start -a android.intent.action.VIEW -d "quicklaunch://search?q=$1" $PKG
}
shot() {
  sleep "${2:-4}"
  adb exec-out screencap -p > "shots/$1.png"
  # The composed result list (logged by debug builds), so results can be checked from the job log.
  echo "=== UI $1"
  adb shell run-as $PKG cat cache/rows.txt
  echo
}

adb shell am start -n $ENTRY; shot 01-empty 3
open_q "chrome"; shot 02-chrome 5
open_q "wifi"; shot 03-wifi
open_q "12*7"; shot 04-calc
open_q "text%20mom%20running%20late"; shot 05-text-mom
open_q "event%20lunch%20with%20sam%20tomorrow%201pm"; shot 06-event
open_q "timer%2010%20min"; shot 07-timer
open_q "ask"; shot 08-ask
open_q "running"; shot 09-notification
open_q "weather%20tomorrow"; shot 10-web 6
open_q "youtube"; shot 11-youtube 6
# Action mode: pick "Send message", choose Mom, type a message.
open_q "message"; sleep 3
adb shell input keyevent 66; shot 12-flow-to 3
adb shell input text "mo"; shot 13-flow-mom 3
adb shell input keyevent 66; shot 14-flow-body 3
adb shell input text "hello%sthere"; shot 15-flow-typed 3
adb shell input keyevent 67; adb shell input keyevent 67
adb shell am start -n $PKG/com.ahmedgeek.quicklaunch.settings.SettingsActivity; shot 16-settings 4

# Auto-send: turn the service and the Messages option on, text a number, and see whether Send gets pressed.
adb shell am force-stop $PKG
printf '%s' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><boolean name="auto_send_messages" value="true" /></map>' > /tmp/settings.xml
adb push /tmp/settings.xml /data/local/tmp/settings.xml
adb shell chmod 644 /data/local/tmp/settings.xml
adb shell run-as $PKG mkdir -p shared_prefs
adb shell run-as $PKG cp /data/local/tmp/settings.xml shared_prefs/settings.xml
adb shell run-as $PKG cat shared_prefs/settings.xml
adb shell settings put secure enabled_accessibility_services $PKG/com.ahmedgeek.quicklaunch.shortcut.AutoSendService
adb shell settings put secure accessibility_enabled 1
sleep 3
adb logcat -c
open_q "text%20mom%20hello%20from%20quick%20launch"; sleep 4
adb shell run-as $PKG cat cache/rows.txt; echo
adb shell input keyevent 66; sleep 2
adb shell run-as $PKG cat cache/rows.txt; echo
adb shell input keyevent 66
sleep 14
adb exec-out screencap -p > shots/20-autosend.png
echo "=== AUTOSEND"
adb logcat -d | grep -i -E "auto-send|QL  " | tail -20
adb shell dumpsys window | grep -E "mCurrentFocus" | head -3
adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 && adb shell cat /sdcard/ui.xml | grep -o -E '(text|content-desc|resource-id)="[^"]+"' | tr '\n' '|' | head -c 3000
echo

adb logcat -d -b crash > shots/crash.txt
echo "=== CRASHES"; cat shots/crash.txt
adb logcat -d -s QL:* AndroidRuntime:E > shots/logcat.txt
echo "=== LOGCAT"; tail -60 shots/logcat.txt
adb shell dumpsys window windows | grep -i -E "QuickLaunch|mCurrentFocus" > shots/windows.txt || true
echo "=== WINDOWS"; cat shots/windows.txt
exit 0
