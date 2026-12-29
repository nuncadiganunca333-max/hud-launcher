mkdir -p shots
REAL=$(which adb); adb() { timeout 60 "$REAL" "$@"; }
P=jp.hud.stone
snap() { adb exec-out screencap -p > shots/$1.png; }
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml shots/last.xml >/dev/null 2>&1
  B=$(grep -oE "(text|content-desc)=\"($1)\"[^>]*bounds=\"[^\"]*\"" shots/last.xml | head -1 | grep -oE '\[[0-9]+,[0-9]+\]' | tr -d '[]' | tr ',\n' '  '); N="$1"; set -- $B
  echo "$N [$*]" >> shots/taps.txt; [ -n "$4" ] && adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 5; }
adb install -r Sculpture-parts.apk
adb shell settings put system screen_off_timeout 1800000
adb shell wm density 420
adb logcat -c
adb shell am start -W -n $P/.MainActivity; sleep 5; snap 1-app
tap 壁紙に設定; sleep 5; snap 2-preview
tap "Set wallpaper|SET WALLPAPER|Apply|壁紙に設定"; snap 3-choose
tap "Home screen|HOME SCREEN|Home and lock screens|Set|ホーム画面"; sleep 4; adb shell input keyevent 3; sleep 6; snap 4-home
# 同じ画面を間をあけて撮り、動いているかを見る
pair() { snap $1-a; sleep 3; snap $1-b; }
pair 5-home
adb shell am start -W -n $P/.MainActivity; sleep 3; adb shell input keyevent 3; sleep 4; pair 6-return
adb shell wm size 1968x2184; sleep 8; pair 7-open
adb shell wm size reset; sleep 8; pair 8-closed
adb shell input keyevent 26; sleep 3; adb shell input keyevent 26; sleep 2; adb shell wm dismiss-keyguard; sleep 4; pair 9-wake
adb shell dumpsys battery unplug; adb shell cmd power set-mode 1; sleep 4; pair 10-saver; adb shell dumpsys power | grep -m2 -i "mIsPowerSaveMode\|mSettingBatterySaverEnabled" > shots/wall.txt
adb logcat -d | grep -E "[EI] Stone|FATAL|E AndroidRuntime" | tail -40 > shots/log.txt
true
