# My Android APK Builds

This repository builds an Android APK from the project archive in the repository root.

## Replace the project

1. Replace the existing `source.zip` with a ZIP containing the complete Android Gradle project.
2. The ZIP must include a Gradle wrapper file named `gradlew` and an Android application module named `:app`.
3. Keep the ZIP at the repository root and name it exactly `source.zip`.
4. Commit and push the replacement. GitHub Actions will start automatically.

The workflow locates `gradlew` inside the archive, so the ZIP may contain one top-level project folder.

## Download the APK

Open the **Actions** tab, select the completed **Build Android APK** run, and download its **Android-APK** artifact.

The workflow currently builds the debug APK with Android SDK 35, NDK 28.2.13676358 and CMake 3.22.1.
