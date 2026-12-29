# 仮想スマホのホームに3つ置いて確かめる
mkdir -p shots
REAL=$(which adb); adb() { timeout 60 "$REAL" "$@"; }
P=jp.hud.shelf
snap() { adb exec-out screencap -p > shots/$1.png; }
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml shots/last.xml >/dev/null 2>&1
  B=$(grep -oE "text=\"($1)\"[^>]*bounds=\"[^\"]*\"" shots/last.xml | head -1 | grep -oE '\[[0-9]+,[0-9]+\]' | tr -d '[]' | tr ',\n' '  '); N="$1"; set -- $B
  echo "$N [$*]" >> shots/taps.txt; [ -n "$4" ] && adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 4; }
adb install -r Home-Widgets.apk
adb shell settings put system screen_off_timeout 1800000
adb shell wm density 420
adb shell pm grant $P android.permission.READ_CALENDAR
adb shell cmd locale set-app-locales $P --locales ja-JP
T=$(date +%s)000
adb shell content insert --uri "content://com.android.calendar/calendars?caller_is_syncadapter=true\&account_name=t\&account_type=LOCAL" --bind account_name:s:t --bind account_type:s:LOCAL --bind name:s:t --bind calendar_displayName:s:t --bind calendar_access_level:i:700 --bind ownerAccount:s:t --bind visible:i:1 --bind sync_events:i:1
for k in -9 -6 -2 0 1; do S=$(( $(date +%s) + k*86400 ))000; adb shell content insert --uri content://com.android.calendar/events --bind calendar_id:i:1 --bind title:s:x --bind dtstart:l:$S --bind dtend:l:$((S+3600000)) --bind eventTimezone:s:UTC; done
for k in -12 -13 2; do S=$(( ($(date +%s)/86400 + k)*86400 ))000; adb shell content insert --uri content://com.android.calendar/events --bind calendar_id:i:1 --bind title:s:a --bind allDay:i:1 --bind dtstart:l:$S --bind dtend:l:$((S+86400000)) --bind eventTimezone:s:UTC; done
adb logcat -c
for w in 月カレンダー 日付と時計 アプリ棚; do adb shell am start -W -n $P/.MainActivity; sleep 6; [ $w = 月カレンダー ] && snap 1-app; tap $w; snap 2-pin-$w; tap "Add to home screen|Add automatically|ホーム画面に追加"; done
adb shell input keyevent 3; sleep 6; snap 3-home
tap 連絡; snap 6-tab
adb shell input swipe 150 1500 950 1500 150; sleep 4; snap 4-left
adb shell input swipe 150 1500 950 1500 150; sleep 4; snap 5-left2
adb shell input swipe 950 1500 150 1500 150; sleep 3; adb shell input swipe 950 1500 150 1500 150; sleep 3; adb shell input swipe 950 1500 150 1500 150; sleep 4; snap 7-right
adb shell dumpsys appwidget | grep -A3 "jp.hud.shelf" | head -60 > shots/widgets.txt
adb logcat -d | grep -E "FATAL|E AndroidRuntime|RemoteViews.*(rror|xcept)|W AppWidget" | tail -40 > shots/log.txt
true
