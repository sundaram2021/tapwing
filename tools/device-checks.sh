#!/usr/bin/env bash
set -euo pipefail
app=io.github.sundaram2021.tapwing
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb install -r app-debug.apk
adb install -r app-debug-androidTest.apk
run_fixture() {
  local marker=$1
  shift
  adb shell am instrument -w "$@" "$app.test/$app.DeviceChecks" | tee fixture.log
  grep -Fq "$marker=PASS" fixture.log
  grep -Fq 'INSTRUMENTATION_CODE: -1' fixture.log
}
adb shell pm clear "$app"
run_fixture status -e preview true
mkdir -p previews
for name in home synthetic tools listening paused verified; do
  adb exec-out run-as "$app" cat "files/$name.png" > "previews/$name.png"
done
adb shell pm clear "$app"
run_fixture keyboard_offline_setup -e keyboardOnly true -e missingPack true
adb shell pm clear "$app"
adb shell pm grant "$app" android.permission.RECORD_AUDIO
adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
run_fixture notification_ready_stop -e notificationOnly true
