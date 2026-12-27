# Private Android test

The full application ID is **io.github.sundaram2021.tapwing**. Release 0.8.0 uses version code 9. Confirm the existing Tapwing listing uses that package and the code is unused and higher than the version on the test device. If either check fails, resolve it before uploading. Never replace a listing or reset a key to make a test pass.

1. Use the **Tapwing-full-unsigned-bundle** artifact from the exact green [Android workflow](https://github.com/sundaram2021/tapwing/actions/workflows/android.yml) revision. Unzip it. Alternatively build the same revision with Android Studio’s **Generate Signed Bundle / APK** wizard and the release build type.
2. Check the upload certificate in Play Console under App integrity. For an established release, sign the bundle locally with that upload key. In a JDK terminal use the commands below. The signing tool prompts for passwords. Compare the SHA-256 fingerprint with the **upload** certificate. Keep all signing material outside chat, source control, build artifacts and logs.
3. Open **Testing → Internal testing** in the existing listing. Confirm only the intended testers are on this track. Complete the applicable Play App Signing, accessibility, foreground microphone service and privacy disclosures. Upload the verified signed bundle to this track, review warnings and start the internal rollout. Leave other tracks unchanged.
4. Copy the opt-in link shown by Play Console when the test is available. Join using an eligible tester account. Install from Play with Play Protect enabled. Verify the installed version, Accessibility disclosure, microphone indicator, Stop, pause, exclusions and the real app interactions described in [testing](testing.md).

```sh
jarsigner -keystore /private/path/upload.jks -signedjar tapwing-play.aab app-release.aab UPLOAD_ALIAS
jarsigner -verify -verbose -certs tapwing-play.aab
keytool -printcert -jarfile tapwing-play.aab
```

The CI test APKs use temporary certificates and different package IDs. Control tests phone access. Float omits both Accessibility services and cannot operate other apps. Neither APK is a Play upload. The unsigned AAB is a publishing input and cannot be installed directly.

[Play internal tests](https://support.google.com/googleplay/android-developer/answer/9845334) · [App signing](https://developer.android.com/studio/publish/app-signing) · [Accessibility policy](https://support.google.com/googleplay/android-developer/answer/10964491) · [Play Protect guidance and appeals](https://developers.google.com/android/play-protect/warning-dev-guidance)
