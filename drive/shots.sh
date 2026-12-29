# 仮想スマホで画面を撮る（Fold7 の閉じた画面・開いた画面と同じ大きさ）
mkdir -p shots
REAL=$(which adb); adb() { timeout 40 "$REAL" "$@"; }
A=jp.hud.drive/.MainActivity
snap() { adb exec-out screencap -p > shots/$1.png; }
adb install -r New-Home.apk
adb shell settings put system screen_off_timeout 1800000
adb shell wm density 420
adb shell cmd locale set-app-locales jp.hud.drive --locales ja-JP
adb logcat -c
adb shell wm size > shots/size.txt
adb shell am start -W -n $A; sleep 12; snap 1-cover
adb shell input tap 540 1020; sleep 5; sleep 5; snap 2-trunk
adb shell input tap 540 1020; sleep 2
adb shell input swipe 540 1500 540 700 250; sleep 8; snap 3-list
adb shell input keyevent 4; sleep 8; snap 4-back
adb shell input swipe 540 1500 540 700 250; sleep 6
adb shell input swipe 540 460 540 1100 250; sleep 8; snap 4b-swipe-down
# 車の画像：撮ったばかりの画面を写真として選び、位置合わせまで通す
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml u.xml >/dev/null 2>&1
  B=$(grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" u.xml | head -1 | grep -o '\[[0-9]*,[0-9]*\]' | tr -d '[]' | tr ',\n' '  '); set -- $B
  echo "tap [$*]" >> shots/taps.txt; [ -n "$4" ] && adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); }
adb push shots/1-cover.png /sdcard/Pictures/test.png
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/test.png; sleep 5
timeout 120 "$REAL" shell content call --uri content://media --method scan_volume --arg external_primary; sleep 3
adb shell input swipe 540 1020 540 1020 1200; sleep 5; snap a-menu
tap 画像を選ぶ; sleep 8; snap b-picker
adb shell uiautomator dump /sdcard/p.xml; adb pull /sdcard/p.xml shots/picker.xml
adb shell input tap 180 1690; sleep 8; snap c-edit
adb shell input swipe 540 1150 540 850 900; sleep 3; snap d-moved
tap 決定; sleep 6; snap e-done
adb shell input swipe 540 1500 540 700 250; sleep 5; snap f-list; adb shell input keyevent 4; sleep 4
adb shell wm size 1968x2184; sleep 6; snap 5-open-portrait
adb shell wm size 2184x1968; sleep 6; snap 6-open
adb shell input tap 480 1000; sleep 6; snap 7-open-trunk
adb shell dumpsys gfxinfo jp.hud.drive | head -40 > shots/gfx.txt
adb shell am force-stop jp.hud.drive; adb shell am start -W -n $A; sleep 8; snap 8-restart
adb logcat -d | grep -E "NewHome|AndroidRuntime|FATAL|ANR in" | tail -80 > shots/log.txt
true
