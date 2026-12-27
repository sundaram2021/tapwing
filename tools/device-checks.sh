#!/usr/bin/env bash
set -euo pipefail
app=io.github.sundaram2021.tapwing
# This script changes Android settings only on the disposable Actions emulator.
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb install -r app-debug.apk
adb install -r app-debug-androidTest.apk
failed=0
mkdir -p previews
run_fixture() {
  local marker=$1
  shift
  adb shell am instrument -w "$@" "$app.test/$app.DeviceChecks" | tee fixture.log
  if ! grep -Fq "$marker=PASS" fixture.log || ! grep -Fq 'INSTRUMENTATION_CODE: -1' fixture.log; then
    echo "::error::Fixture $marker failed"
    adb logcat -d -t 300 AndroidRuntime:E '*:S' | tail -45
    failed=1
  fi
}
voice_grants() {
  adb shell pm clear "$app"
  adb shell pm grant "$app" android.permission.RECORD_AUDIO
  adb shell pm grant "$app" android.permission.POST_NOTIFICATIONS
}
adb shell pm clear "$app"
run_fixture status -e preview true
for name in home synthetic tools listening paused verified; do
  adb exec-out run-as "$app" cat "files/$name.png" > "previews/$name.png" || true
done
adb shell pm clear "$app"
run_fixture keyboard_offline_setup -e keyboardOnly true -e missingPack true
voice_grants
run_fixture notification_ready_stop -e notificationOnly true
voice_grants
(
  sleep 5
  adb shell settings put secure enabled_accessibility_services "$app/.PhoneAccess"
  adb shell settings put secure accessibility_enabled 1
) &
run_fixture phone_stop -e phoneOnly true
wait
exit "$failed"
