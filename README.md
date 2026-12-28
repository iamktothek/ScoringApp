# ScoringApp

Android app that scores a 25yd small-bore card automatically from an SVBONY SC002 Wi-Fi camera.

- `core/` pure-Kotlin geometry and scoring, unit tested (`./gradlew :core:test`)
- `app/` Android app (Jetpack Compose), builds in Android Studio or via CI
- `prototype/` Python/OpenCV reference used to validate the detection approach
- `docs/DESIGN.md` design decisions and status

CI builds the debug APK on every push; download it from the Actions run's artifacts.
