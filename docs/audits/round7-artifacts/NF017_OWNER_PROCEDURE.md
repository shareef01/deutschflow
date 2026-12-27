# NF-017 owner-only verification (NOT executed; speech pack not downloaded)
Why not `./gradlew connectedDebugAndroidTest`: Gradle's connected tasks install and uninstall on EVERY attached device, bypassing tools/lib/adb-guard.sh (the README line 44 and CI use it for CI emulators only). Use targeted adb instead.
1. Start only your own disposable AVD (name starts `audit_`); detach other devices. `adb devices` must list exactly one `emulator-NNNN`.
2. Verify: `adb -s emulator-5554 emu avd name` prints your audit_ AVD; `adb -s emulator-5554 shell getprop ro.kernel.qemu` prints 1.
3. In that emulator's Settings, you (the owner) download the German speech pack (about 58 MB). Not done by Claude.
4. `./gradlew --offline assembleDebug assembleDebugAndroidTest` (build only).
5. `adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk` and `adb -s emulator-5554 install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`.
6. `adb -s emulator-5554 shell am instrument -w -e class com.aus.deutschflow.service.OnDeviceRecognitionTest#aGermanSessionRunsOnTheOnDeviceEngine com.aus.deutschflow.debug.test/androidx.test.runner.AndroidJUnitRunner`
7. Pass = exactly `OK (1 test)`. A skip, `OK (0 tests)` or failure is NOT a pass. NF-017 stays open until this passes.
