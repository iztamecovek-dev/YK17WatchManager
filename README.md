# YK17 Watch Manager

Android project for the YK17 smartwatch.

## Build with GitHub Actions

1. Upload the contents of this folder to a new GitHub repository.
2. Open **Actions**.
3. Select **Android Build**.
4. Choose **Run workflow**.
5. After the build finishes, open the workflow run and download the artifact:
   `YK17-Watch-Manager-debug`

## Project structure

- `app/` — Android application
- `.github/workflows/android.yml` — GitHub Actions build
- `build.gradle.kts` — root Gradle configuration
- `settings.gradle.kts` — project/repository configuration

## Important

The project contains the Android/BLE foundation and Topstep WearKit dependencies. Actual YK17 watch-face transfer still needs to be validated against the watch's BLE protocol and the exact SDK/API supported by this device.
