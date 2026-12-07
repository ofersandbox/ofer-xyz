#!/bin/zsh
# Builds the Add Piece app and installs it on the Android phone plugged in by USB
# (with USB debugging turned on).   npm run app:install
cd "${0:A:h}" || exit 1
# Gradle 8.13 needs Java 17–21 (Android Studio's newest bundled Java is too new).
export JAVA_HOME=$(/usr/libexec/java_home -v 21 2>/dev/null || /usr/libexec/java_home -v 17 2>/dev/null)
ADB="$HOME/Library/Android/sdk/platform-tools/adb"
if ! "$ADB" devices | grep -q 'device$'; then
  echo "No phone found. Plug it in by USB, turn on USB debugging, and tap Allow on the phone."
  exit 1
fi
./gradlew -q installDebug && echo "✓ Installed. Open \"Add Piece\" on the phone."
