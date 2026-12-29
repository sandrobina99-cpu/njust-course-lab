#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -x "${JAVA_HOME:-}/bin/javac" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
elif [ -x /opt/homebrew/opt/openjdk@21/bin/javac ]; then
  export PATH="/opt/homebrew/opt/openjdk@21/bin:$PATH"
fi
jar=.local/json-20240303.jar
mkdir -p .local
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
if [ ! -f "$jar" ]; then
  curl -fsSL --max-time 45 https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar -o "$work/json.jar"
  mv "$work/json.jar" "$jar"
fi
echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $jar" | shasum -a 256 -c -
javac -encoding UTF-8 -cp "$jar" -d "$work" app/java/com/sol/coursetable/ReleaseInfo.java app/java/com/sol/coursetable/UpdateClient.java tests/ReleaseInfoTest.java tests/UpdateClientTest.java
java -cp "$work:$jar" com.sol.coursetable.ReleaseInfoTest
java -cp "$work:$jar" com.sol.coursetable.UpdateClientTest
src=app/java/com/sol/coursetable
javac -encoding UTF-8 -cp "$jar" -d "$work" "$src"/{Grade,GradeBook,GradeHtmlParser,HtmlTables}.java tests/GradeBookTest.java
java -cp "$work:$jar" com.sol.coursetable.GradeBookTest
javac -encoding UTF-8 -d "$work" "$src"/{NjustLogin,LoginWatcher}.java tests/LoginWatcherTest.java
java -cp "$work" com.sol.coursetable.LoginWatcherTest
if command -v node >/dev/null; then
  java -cp "$work" com.sol.coursetable.LoginWatcherTest --script | node tests/LoginPageTest.js
fi
sdk="${ANDROID_SDK:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}}"
platform="$(ls -1 "$sdk/platforms" 2>/dev/null | sort -V | tail -1 || true)"
api="${ANDROID_JAR:-$sdk/platforms/$platform/android.jar}"
if [ -f "$api" ]; then
  javac -encoding UTF-8 -cp "$work:$jar:$api" -d "$work" "$src/NjustPages.java" tests/SchoolMenuTest.java
  java -cp "$work:$jar:$api" com.sol.coursetable.SchoolMenuTest
fi
