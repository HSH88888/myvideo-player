#!/bin/sh
# MyVideo Player v1.1.0 빌드 스크립트 — Rust 엔진(arm64) + Android 앱 + 릴리스 서명.
#
#   ./build.sh              # 전체 빌드 → dist/myvideo-player-1.1.0.apk
#   ./build.sh --no-rust    # Rust 는 그대로 두고 앱만 다시 빌드
#
# Gradle 없이 aapt2 → javac → d8 → pack_apk → zipalign → apksigner 순서로 만든다.
# 버전은 app/AndroidManifest.xml 의 versionCode/versionName 이 실제로 쓰인다 — 둘을 함께 올린다.
#
# 키스토어: app/myvideo.keystore (저장소에 함께 둔다 — 업데이트가 같은 키로 덮어 설치되도록).
# 비밀번호는 **저장소에 적지 않는다**: 환경변수 MYVIDEO_KS_PASS 또는 app/.kspass 파일
# (git 에 올리지 않는다). 없으면 여기서 멈춘다.
set -eu

cd "$(dirname "$0")"
ROOT=$(pwd)

SDK=${ANDROID_SDK_ROOT:-/workspace/toolchain/android-sdk}
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
JDK=${JAVA_HOME:-}
if [ -z "$JDK" ] || [ ! -x "$JDK/bin/javac" ]; then
    for c in /workspace/toolchain/jdk-17.0.21+9 /workspace/jdk/jdk-17.0.21.1+2 /workspace/toolchain/jdk17; do
        if [ -x "$c/bin/javac" ]; then JDK=$c; break; fi
    done
fi
CARGO_BIN=${CARGO_HOME:-/workspace/.cargo}/bin
NDK_CLANG="$SDK/ndk/aarch64-linux-android26-clang.sh"
HOST_LINKER=/workspace/toolchain/cc-gnu.sh

VERSION=1.1.0
VCODE=2
KS=app/myvideo.keystore
KS_ALIAS=myvideo
KS_PASS_FILE=app/.kspass

export PATH="$CARGO_BIN:$JDK/bin:$PATH"
export CARGO_HOME=${CARGO_HOME:-/workspace/.cargo}
export RUSTUP_HOME=${RUSTUP_HOME:-/workspace/.rustup}
export JAVA_HOME="$JDK"

KS_PASS=${MYVIDEO_KS_PASS:-}
if [ -z "$KS_PASS" ] && [ -f "$KS_PASS_FILE" ]; then
    KS_PASS=$(cat "$KS_PASS_FILE")
fi
if [ -z "$KS_PASS" ]; then
    echo "!! 키스토어 비밀번호가 없습니다 — MYVIDEO_KS_PASS 환경변수나 $KS_PASS_FILE 파일을 두세요." >&2
    echo "   (이 저장소는 비밀번호를 적지 않는다. 새로 만들 때는: sh tools/new-keystore.sh)" >&2
    exit 1
fi

BUILD=build
DIST=dist
mkdir -p "$DIST"

echo "==> 0/6 키스토어 (없으면 이 자리에서 만든다)"
if [ ! -f "$KS" ]; then
    "$JDK/bin/keytool" -genkeypair -keystore "$KS" -alias "$KS_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 10000 \
        -storepass "$KS_PASS" -keypass "$KS_PASS" \
        -dname "CN=MyVideo Player, OU=MyVideo, O=HSH88888, L=Dongtan, ST=Gyeonggi, C=KR"
    echo "    새 키스토어: $KS (이 파일을 잃으면 업데이트를 덮어 설치할 수 없습니다)"
fi

echo "==> 1/6 Rust 엔진 (arm64-v8a, 초경량 release)"
if [ "${1:-}" != "--no-rust" ]; then
    ( cd rust && \
      CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$NDK_CLANG" \
      CARGO_TARGET_X86_64_UNKNOWN_LINUX_GNU_LINKER="$HOST_LINKER" \
      cargo build -p myvideo-jni --release --target aarch64-linux-android )
fi
SO=rust/target/aarch64-linux-android/release/libmyvideo.so
[ -f "$SO" ] || { echo "!! $SO 가 없습니다. Rust 빌드가 실패했습니다."; exit 1; }

echo "==> 2/6 리소스 컴파일 (aapt2)"
rm -rf "$BUILD"
mkdir -p "$BUILD/res" "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"
"$BT/aapt2" compile --dir app/res -o "$BUILD/res/resources.zip"

echo "==> 3/6 리소스 링크 + Manifest"
"$BT/aapt2" link \
    -o "$BUILD/base.apk" \
    -I "$PLATFORM" \
    --manifest app/AndroidManifest.xml \
    -R "$BUILD/res/resources.zip" \
    --java "$BUILD/gen" \
    --min-sdk-version 30 \
    --target-sdk-version 34 \
    --version-code "$VCODE" \
    --version-name "$VERSION" \
    --auto-add-overlay

echo "==> 4/6 Java 컴파일 + dex (d8)"
find app/src "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
if ! "$JDK/bin/javac" -nowarn -source 8 -target 8 \
    -bootclasspath "$PLATFORM" -classpath "$PLATFORM" \
    -d "$BUILD/classes" @"$BUILD/sources.txt" > "$BUILD/javac.log" 2>&1; then
    echo "!! Java 컴파일 실패:"; grep -v "^Note:" "$BUILD/javac.log" | head -40; exit 1
fi
for f in MainActivity VideoListView VideoList VideoCatalog VideoFmt Clip MediaNames MyVideoCore \
         MediaQuery Thumbs VideoPlayer PlayerBars PlayerState PlayerGesture Rotation VideoFit \
         Dos DosDialog AppUpdate Files UpdateProvider RustEngineNative RustVideoEngine; do
    [ -f "$BUILD/classes/com/hsh/myvideo/$f.class" ] || { echo "!! $f.class 가 없습니다"; exit 1; }
done

find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
"$BT/d8" --release --min-api 30 --lib "$PLATFORM" --output "$BUILD/dex" @"$BUILD/classes.txt"

echo "==> 5/6 APK 묶기 (dex + libmyvideo.so) + zipalign"
python3 tools/pack_apk.py "$BUILD/base.apk" "$BUILD/dex/classes.dex" "$SO" "$BUILD/packed.apk"
"$BT/zipalign" -f 4 "$BUILD/packed.apk" "$BUILD/aligned.apk"

echo "==> 6/6 릴리스 서명 (apksigner)"
"$BT/apksigner" sign \
    --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
    --ks-key-alias "$KS_ALIAS" \
    --out "$DIST/myvideo-player-$VERSION.apk" "$BUILD/aligned.apk"
"$BT/apksigner" verify --print-certs "$DIST/myvideo-player-$VERSION.apk" | head -6

SZ=$(wc -c < "$DIST/myvideo-player-$VERSION.apk")
echo
echo "==> 완료: $DIST/myvideo-player-$VERSION.apk  (${SZ} bytes = $(awk "BEGIN{printf \"%.2f\", $SZ/1024}") KB)"
