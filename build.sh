#!/usr/bin/env bash
# 轻量构建：javac + aapt2 + d8 + zipalign + apksigner（不依赖 Gradle/AGP）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
TC="$(cd "$ROOT/../toolchain" && pwd)"
JDK="$TC/jdk"
SDK="$TC/sdk"
ANDROID_JAR="$SDK/platforms/android-36/android.jar"
BT="$SDK/build-tools/36.0.0"
OUT="$ROOT/build"

export JAVA_HOME="$(cygpath -w "$JDK")"
export PATH="$JDK/bin:$PATH"

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/gen"

echo "[1/6] resolve libxposed 102"
VERSION=102.0.0
CACHE="$TC/libxposed/$VERSION"
mkdir -p "$CACHE"
dependency() {
  local name="$1" expected="$2" aar="$CACHE/$1.aar"
  if [[ ! -f "$aar" ]] || [[ "$(sha256sum "$aar" | cut -d' ' -f1)" != "$expected" ]]; then
    curl --fail --location --silent --show-error --connect-timeout 10 --max-time 90 \
      "https://repo.maven.apache.org/maven2/io/github/libxposed/$name/$VERSION/$name-$VERSION.aar" -o "$aar"
  fi
  echo "$expected  $aar" | sha256sum --check --status
  mkdir -p "$OUT/lib/$name"
  (cd "$OUT/lib/$name" && "$JDK/bin/jar.exe" xf "$(cygpath -w "$aar")" classes.jar)
}
dependency api 423484a6e1807e7a423c4b88fcd8176d104318259d91791877fed88fe91479d0
dependency service a665e4af4638924047f5d5cb610553e15bc2c0ea2ce64a27afb6dee257ff014c
dependency interface 4e0b76d6050be1d3dc0d35525180ad7d9b60a47fd8d8fe1d18c2bdc840be9ddb
API="$OUT/lib/api/classes.jar"
SERVICE="$OUT/lib/service/classes.jar"
BINDER="$OUT/lib/interface/classes.jar"

echo "[2/6] compile module"
"$JDK/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$(cygpath -wp "$BT/core-lambda-stubs.jar:$ANDROID_JAR")" -classpath "$(cygpath -wp "$API:$SERVICE:$BINDER")" \
  -d "$OUT/classes" $(find "$ROOT/src" -name '*.java')

echo "[3/6] dex"
"$BT/d8.bat" --lib "$ANDROID_JAR" --lib "$API" --min-api 34 \
  --output "$OUT/dex" "$SERVICE" "$BINDER" $(find "$OUT/classes" -name '*.class')

echo "[4/6] resources"
"$BT/aapt2.exe" compile --dir "$ROOT/res" -o "$OUT/res.zip"
"$BT/aapt2.exe" link -o "$OUT/unsigned.apk" -I "$ANDROID_JAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  --java "$OUT/gen" "$OUT/res.zip"

echo "[5/6] package dex and assets"
# Windows 版 aapt2 会在嵌套资源路径中写入反斜杠，由 jar 按 APK 路径打包。
"$JDK/bin/jar.exe" uf "$OUT/unsigned.apk" -C "$OUT/dex" classes.dex -C "$ROOT" assets -C "$ROOT" META-INF
"$BT/zipalign.exe" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"

echo "[6/6] sign"
if [ ! -f "$ROOT/debug.keystore" ]; then
  "$JDK/bin/keytool.exe" -genkeypair -keystore "$ROOT/debug.keystore" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US"
fi
"$BT/apksigner.bat" sign --ks "$ROOT/debug.keystore" --ks-pass pass:android \
  --key-pass pass:android --ks-key-alias androiddebugkey \
  --out "$ROOT/backhold.apk" "$OUT/aligned.apk"
"$BT/apksigner.bat" verify --print-certs "$ROOT/backhold.apk" | head -n 5
ls -l "$ROOT/backhold.apk"
