# SplitScreenX 4.0 development

Run from repository root on Linux with JDK 17, Android SDK 37, Git, Python 3, curl and unzip.
The root app is the v3.3 input. Do not build the root project for v4.

    bash integration/test.sh
    bash integration/prepare.sh
    cd vela
    bash gradlew :app:compileDebugJavaWithJavac :app:processDebugResources

Use a clean checkout. The prepared vela directory is the v4 project. It uses the pinned PimpinPumpkin/Vela revision in vela.rev (GPL-3.0, see the fetched LICENSE), its Application, AndroidX service and navigation code. The SplitScreenX projection host runs in that same application. No standalone Vela installation is needed by design. YT Auto is still a separate media provider. Waze remains optional.

Release is on hold. Before distribution review licenses including the projection AAR, retain upstream notices, and provide corresponding source under GPLv3. No signing keys or APK upload in this workflow.

## Pending tests on target hardware
- Clean install and upgrade from v3.3 with flip, clock and 60/40 settings. Verify one launcher and no separate Vela package. Allow location from Maps and start guidance while parked.
- Verify actual map tiles, live location and maneuvers in the left third. Start YT Auto while parked, check right two thirds for decoded frames and working controls. Record measured panel bounds excluding divider, screenshot and device logs. Blank frames fail.
- Stop video before driving. Check pause/resume, disconnect/reconnect, route end, denied location, missing media service, thermal pause and Waze fallback. Never infer a successful car session from arithmetic, preview or compile checks.
