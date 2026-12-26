#!/bin/bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
APP="$ROOT/app"
OUT="$ROOT/build"

# ---- 定位 Android SDK -------------------------------------------------
SDK="${ANDROID_SDK:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}}"
if [ -z "$SDK" ]; then
  for cand in "$ROOT/sdk" "$HOME/Library/Android/sdk" "$HOME/Android/Sdk"; do
    if [ -d "$cand" ]; then SDK="$cand"; break; fi
  done
fi
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "找不到 Android SDK，请设置 ANDROID_SDK 或 ANDROID_HOME" >&2
  exit 1
fi

# build-tools：默认取版本号最大的一个
if [ -z "${BUILD_TOOLS:-}" ]; then
  BT="$(ls -1 "$SDK/build-tools" | sort -V | tail -1)"
  BT="$SDK/build-tools/$BT"
else
  BT="$BUILD_TOOLS"
fi

# android.jar：默认取版本号最大的平台
if [ -z "${ANDROID_JAR:-}" ]; then
  PLATFORM="$(ls -1 "$SDK/platforms" | sort -V | tail -1)"
  ANDROID_JAR="$SDK/platforms/$PLATFORM/android.jar"
fi

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$ANDROID_JAR"; do
  if [ ! -e "$f" ]; then echo "缺少构建工具：$f" >&2; exit 1; fi
done

# ---- 定位 JDK ---------------------------------------------------------
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME:-}/bin/javac" ]; then
  for cand in /opt/homebrew/opt/openjdk@21 /opt/homebrew/opt/openjdk \
              /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/default-java; do
    if [ -x "$cand/bin/javac" ]; then JAVA_HOME="$cand"; break; fi
  done
fi
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
  export JAVA_HOME
  export PATH="$JAVA_HOME/bin:$PATH"
  JAVAC="$JAVA_HOME/bin/javac"
else
  JAVAC=javac
fi

# ---- aapt2 / zipalign -------------------------------------------------
# Linux aarch64 上官方二进制是 x86_64，需要 qemu；macOS 和 x86_64 直接跑原生二进制。
if [ "$(uname -s)" = "Linux" ] && [ "$(uname -m)" != "x86_64" ]; then
  QEMU="${QEMU:-qemu-x86_64-static}"
  if [ -x /usr/x86_64-linux-gnu/lib/ld-linux-x86-64.so.2 ]; then
    QEMU_LD=/usr/x86_64-linux-gnu/lib/ld-linux-x86-64.so.2
    QEMU_LIB=/usr/x86_64-linux-gnu/lib
  else
    QEMU_LD=/opt/amd64/usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2
    QEMU_LIB=/opt/amd64/usr/lib/x86_64-linux-gnu
  fi
  AAPT2_RUN="$QEMU $QEMU_LD --library-path $QEMU_LIB $BT/aapt2"
  ZIPALIGN_RUN="$QEMU $QEMU_LD --library-path $QEMU_LIB $BT/zipalign"
else
  AAPT2_RUN="$BT/aapt2"
  ZIPALIGN_RUN="$BT/zipalign"
fi

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] aapt2 compile"
$AAPT2_RUN compile --dir "$APP/res" -o "$OUT/res.zip"

echo "[2/6] aapt2 link"
$AAPT2_RUN link \
  -o "$OUT/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  --java "$OUT/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  "$OUT/res.zip"

echo "[3/6] javac"
find "$APP/java" "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVAC" -nowarn -source 11 -target 11 -encoding UTF-8 \
  -classpath "$ANDROID_JAR" -d "$OUT/classes" @"$OUT/sources.txt"

echo "[4/6] d8"
find "$OUT/classes" -name '*.class' > "$OUT/classes.txt"
"$BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output "$OUT/dex" @"$OUT/classes.txt"

echo "[5/6] package + align"
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q "$OUT/unsigned.apk" classes.dex)
$ZIPALIGN_RUN -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[6/6] sign"
KS="$ROOT/.local/release.p12"
STORE="$ROOT/.local/release.pass"
if [ ! -f "$KS" ]; then
  if [ "${RELEASE:-0}" = 1 ] || [ -f "$STORE" ] || [ -f "$ROOT/keystore.jks" ]; then
    echo "未找到原签名文件，已停止发布" >&2
    exit 1
  fi
  echo "使用本机开发签名，仅供测试，无法覆盖正式版本"
  mkdir -p "$ROOT/.local"
  KS="$ROOT/.local/development.jks"
  STORE="$ROOT/.local/development.pass"
  if [ ! -f "$KS" ]; then
    (umask 077; openssl rand -hex 24 > "$STORE")
    keytool -genkeypair -keystore "$KS" -alias dev -keyalg RSA -keysize 2048 \
      -validity 10000 -storepass:file "$STORE" -keypass:file "$STORE" \
      -dname "CN=Local Development" >/dev/null 2>&1
  fi
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass "file:$STORE" \
  --min-sdk-version 26 --out "$OUT/CourseTable.apk" "$OUT/aligned.apk"
CERTS="$("$BT/apksigner" verify --print-certs "$OUT/CourseTable.apk")"
echo "$CERTS" | head -4
if [ "${RELEASE:-0}" = 1 ]; then
  fingerprint="$(echo "$CERTS" | awk '/certificate SHA-256 digest:/ {print $NF}')"
  if [ "$fingerprint" != 5c542d092e4503d6382eb5eaacc1be5e051e6b3ca8488b8e47c47ef28cfd4e0b ]; then
    echo "签名不匹配，已停止发布" >&2
    exit 1
  fi
fi

# 发布前检查成品。检查程序放在 app 目录外，不会打入安装包。
java "$ROOT/tests/CheckRelease.java" "$APP/java/com/sol/coursetable/Prefs.java" "$OUT/CourseTable.apk"

# 额外导出一份带版本号的安装包到项目根目录
VERSION="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$APP/AndroidManifest.xml" | head -1)"
if [ -n "$VERSION" ]; then
  cp "$OUT/CourseTable.apk" "$ROOT/南理课研所-v$VERSION.apk"
  ls -lh "$ROOT/南理课研所-v$VERSION.apk"
fi

ls -lh "$OUT/CourseTable.apk"
