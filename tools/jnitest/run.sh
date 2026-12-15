#!/bin/sh
# JNI 통합 시험: 호스트 JVM 에서 libmyvideo.so 를 실제로 불러 Java↔Rust 경계를 검사한다.
#   글자·목록(MyVideoCore) 과 재생 엔진(RustEngineNative — 작은 FLV 를 만들어 열고 패킷·시크까지).
set -eu
cd "$(dirname "$0")"
JDK=${JAVA_HOME:-}
if [ -z "$JDK" ] || [ ! -x "$JDK/bin/javac" ]; then
    for c in /workspace/toolchain/jdk-17.0.21+9 /workspace/jdk/jdk-17.0.21.1+2 /workspace/toolchain/jdk17; do
        if [ -x "$c/bin/javac" ]; then JDK=$c; break; fi
    done
fi
CARGO_HOME=${CARGO_HOME:-/workspace/.cargo}
export PATH="$CARGO_HOME/bin:$JDK/bin:$PATH"
export RUSTUP_HOME=${RUSTUP_HOME:-/workspace/.rustup}
export CARGO_TARGET_X86_64_UNKNOWN_LINUX_GNU_LINKER=/workspace/toolchain/cc-gnu.sh

( cd ../../rust && cargo build -p myvideo-jni --release --target x86_64-unknown-linux-gnu )

SRC=../../app/src/com/hsh/myvideo
rm -rf out
mkdir -p out
"$JDK/bin/javac" -encoding UTF-8 -d out \
    "$SRC/MyVideoCore.java" "$SRC/VideoFmt.java" "$SRC/Clip.java" "$SRC/MediaNames.java" \
    "$SRC/VideoCatalog.java" "$SRC/VideoList.java" "$SRC/RustEngineNative.java" JniTest.java
"$JDK/bin/java" -Djava.library.path="../../rust/target/x86_64-unknown-linux-gnu/release" \
    -cp out com.hsh.myvideo.JniTest
