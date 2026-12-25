set -x; A=com.ashesremain.velox
adb install -r v3.apk; adb install -r probe.apk; adb shell am start -n p/.M; sleep 3; adb shell mkdir -p /sdcard/Android/data/p/files; adb push v4.apk /sdcard/Android/data/p/files/v.apk; adb shell am force-stop p; adb logcat -c; adb shell am start -n p/.M; sleep 4
adb logcat -d -s PROBE:I | tee out.txt
