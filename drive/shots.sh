# 仮想スマホで画面を撮る（Fold7 の閉じた画面・開いた画面と同じ大きさ）
mkdir -p shots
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
adb shell wm size 1968x2184; sleep 6; snap 5-open-portrait
adb shell wm size 2184x1968; sleep 6; snap 6-open
adb shell input tap 480 1000; sleep 6; snap 7-open-trunk
adb shell dumpsys gfxinfo jp.hud.drive | head -40 > shots/gfx.txt
adb logcat -d | grep -E "NewHome|AndroidRuntime|FATAL|ANR in" | tail -80 > shots/log.txt
true
