#!/usr/bin/env bash
set -euo pipefail
app=io.github.sundaram2021.tapwing
# This script changes Android settings only on the disposable Actions emulator.
[[ "${GITHUB_ACTIONS:-}" == true && "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
go_offline() {
  adb shell cmd connectivity airplane-mode enable
  adb shell svc data disable
  adb shell svc wifi disable
  adb shell cmd wifi set-wifi-enabled disabled || adb shell svc wifi disable
  sleep 1
  adb shell dumpsys connectivity | grep -m1 'Active default network' || true
}
go_offline
(cd control && sha256sum -c SHA256SUMS)
adb install -r control/app-control.apk
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$app.live/$app.MainActivity" | tee control.log
grep -Fq 'Status: ok' control.log
sleep 1
adb shell pidof "$app.live"
adb shell pm path "$app.live"
adb shell am force-stop "$app.live"
sha256sum -c SHA256SUMS
adb install -r app-preview.apk
for sample in 1 2 3 4 5; do
  adb shell am force-stop "$app.voiceonly"
  adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$app.voiceonly/$app.MainActivity" | tee launch.log
  grep -Fq 'Status: ok' launch.log
  grep -Fq 'LaunchState: COLD' launch.log
  sleep 1
  adb shell pidof "$app.voiceonly"
done
adb shell dumpsys meminfo "$app.voiceonly" | grep 'TOTAL PSS' || true
failed=0
adb install -r debug/app-debug.apk
adb install -r androidTest/debug/app-debug-androidTest.apk
adb shell settings put global animator_duration_scale 1
python3 tools/check-preview.py || failed=1
adb shell settings put global animator_duration_scale 0
adb shell am force-stop "$app.voiceonly"
adb shell am force-stop "$app.test"
mkdir -p previews
run_fixture() {
  local marker=$1
  shift
  go_offline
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
grep -Fq "offline_sign_in_retry=PASS" fixture.log || failed=1
for name in home synthetic tools listening paused verified pointer mini; do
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
adb shell settings put global animator_duration_scale 1
adb shell getprop ro.build.version.release
adb shell pm list packages | grep -E 'clock|calculator|contacts' || true
run_fixture phone_stop -e phoneOnly true
for check in ordinary_app_consent system_clock_navigation exclusions ordinary_app_chain voice_grid changed_draft_rejected one_time_consent; do
  grep -Fq "$check=PASS" fixture.log || failed=1
done
wait
grep -Fq "continuous_floating_search=PASS" fixture.log || failed=1
grep -Fq "keyboard_search=PASS" fixture.log || failed=1
grep -Fq "cancel_before_launch=PASS" fixture.log || failed=1
grep -Fq "one_command_visible_search=PASS" fixture.log || failed=1
grep -Fq "floating_answer=PASS" fixture.log || failed=1
grep -Fq "floating_back=PASS" fixture.log || failed=1
grep -Fq "minimized_voice_and_background_launch=PASS" fixture.log || failed=1
grep -Fq "cursor_before_dispatch=PASS" fixture.log || failed=1
adb exec-out run-as "$app" cat files/bubble.png > previews/bubble.png || true
adb shell settings put global animator_duration_scale 0
voice_grants
run_fixture fresh_scan_after_dropped_select -e switchTimeout true -e droppedSelect true
exit "$failed"
