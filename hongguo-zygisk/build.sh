#!/usr/bin/env bash
# 构建 Zygisk 模块 zip。需要：JDK 17、Android SDK（platform + build-tools）、NDK、curl、zip。
#
#   bash hongguo-zygisk/build.sh
#
# 产物：build/hongguo-zygisk.zip
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/.." && pwd)"
OUT="$REPO/build/hongguo-zygisk"
STAGE="$OUT/stage"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "! 找不到 Android SDK（ANDROID_HOME）" >&2
  exit 1
fi
PLATFORM="$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)"
ANDROID_JAR="$PLATFORM/android.jar"
D8="$(ls -d "$SDK"/build-tools/*/d8 | sort -V | tail -1)"
NDK="${ANDROID_NDK_HOME:-$(ls -d "$SDK"/ndk/* | sort -V | tail -1)}"

echo "==> 清理"
rm -rf "$OUT"
mkdir -p "$OUT/apk" "$OUT/dex" "$OUT/classes" "$STAGE/zygisk"

echo "==> 1/5 构建模块 APK（供提取 classes.dex）"
cd "$REPO"
./gradlew assembleRelease --no-daemon -q
APK="$(ls "$REPO"/app/build/outputs/apk/release/*.apk | head -1)"
unzip -o -q "$APK" 'classes*.dex' -d "$OUT/apk"
unzip -o -q "$APK" 'lib/arm64-v8a/libdexkit.so' -d "$OUT/apk"

echo "==> 2/5 取 Pine（ART hook 后端）"
curl -fsSL -o "$OUT/pine.aar" \
  https://repo1.maven.org/maven2/top/canyie/pine/core/0.3.0/core-0.3.0.aar
unzip -o -q "$OUT/pine.aar" -d "$OUT/pine"

echo "==> 3/5 编译 bridge 并打 dex"
LIBXPOSED="$REPO/standalone/libs/libxposed-api-102.jar"
javac -encoding UTF-8 -source 8 -target 8 -nowarn \
  -classpath "$ANDROID_JAR:$LIBXPOSED:$OUT/pine/classes.jar" \
  -d "$OUT/classes" \
  $(find "$HERE/bridge" -name '*.java')

# d8 不接受目录作为输入，必须显式列出每个 .class
mapfile -t BRIDGE_CLASSES < <(find "$OUT/classes" -name '*.class')
"$D8" --release --min-api 29 --lib "$ANDROID_JAR" --output "$OUT/dex" \
  "${BRIDGE_CLASSES[@]}" "$LIBXPOSED" "$OUT/pine/classes.jar"

echo "==> 4/5 交叉编译 Zygisk 库"
cmake -S "$HERE/jni" -B "$OUT/native" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 \
  -DCMAKE_BUILD_TYPE=Release >/dev/null
cmake --build "$OUT/native" -j "$(nproc)" >/dev/null

echo "==> 5/5 打包"
cp "$HERE/module/module.prop" "$STAGE/"
cp "$HERE/module/customize.sh" "$STAGE/"
cp "$OUT/dex/classes.dex" "$STAGE/bridge.dex"
cp "$OUT/pine/jni/arm64-v8a/libpine.so" "$STAGE/libpine.so"
cp "$OUT/apk/lib/arm64-v8a/libdexkit.so" "$STAGE/libdexkit.so"
cp "$OUT/native/libhongguo_zygisk.so" "$STAGE/zygisk/arm64-v8a.so"

i=0
for dex in $(ls "$OUT"/apk/classes*.dex | sort -V); do
  if [ "$i" -eq 0 ]; then
    cp "$dex" "$STAGE/module.dex"
  else
    cp "$dex" "$STAGE/module$((i + 1)).dex"
  fi
  i=$((i + 1))
done

chmod 0755 "$STAGE/zygisk/arm64-v8a.so"
(cd "$STAGE" && zip -qr "$OUT/hongguo-zygisk.zip" .)
echo "==> 完成: $OUT/hongguo-zygisk.zip"
