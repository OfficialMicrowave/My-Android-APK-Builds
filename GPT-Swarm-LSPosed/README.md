# GPT Swarm LSPosed 0.5.1-alpha

Android LSPosed/Xposed module source archive for package `org.officialmicrowave.gptswarm`, scoped in code to ChatGPT Android package `com.openai.chatgpt`.

The GitHub Actions workflow at `.github/workflows/gpt-swarm-build.yml` extracts `source.tar.gz`, runs unit tests and assembles a debug APK with JDK 17, Android SDK 35 and Gradle 8.9. It validates APK ZIP integrity, manifest, DEX, Xposed entry point, application ID and ChatGPT target before uploading artifacts for 14 days.

UI automation is not claimed to be device-verified. A fresh UI Probe and runtime testing on the target phone are still required.
