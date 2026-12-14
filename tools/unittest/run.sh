#!/bin/sh
# 순수 자바 단위 시험 — 안드로이드 없이 JVM 에서 그대로 돈다.
#   동영상 목록(정렬·찾기·폴더) · 시간/크기 글자 · 플레이어 제어(배속·화면 비율·회전·확대·이동) ·
#   제어 바 자리 · 화면 좌우 제스처 · 회전 때 영상 자리 · 버전 표시·업데이트 확인.
set -eu
cd "$(dirname "$0")"
JDK=${JAVA_HOME:-}
if [ -z "$JDK" ] || [ ! -x "$JDK/bin/javac" ]; then
    for c in /workspace/toolchain/jdk-17.0.21+9 /workspace/jdk/jdk-17.0.21.1+2 /workspace/toolchain/jdk17; do
        if [ -x "$c/bin/javac" ]; then JDK=$c; break; fi
    done
fi
SRC=../../app/src/com/hsh/myvideo
T=com/hsh/myvideo
rm -rf out
mkdir -p out

"$JDK/bin/javac" -encoding UTF-8 -d out \
    "$SRC/Clip.java" "$SRC/MediaNames.java" "$SRC/VideoFmt.java" "$SRC/VideoCatalog.java" \
    "$SRC/VideoList.java" "$SRC/MyVideoCore.java" "$SRC/PlayerBars.java" "$SRC/PlayerState.java" \
    "$SRC/PlayerGesture.java" "$SRC/Rotation.java" "$SRC/VideoFit.java" "$SRC/AppUpdate.java" \
    "$T/ClipTest.java" "$T/VideoFmtTest.java" "$T/VideoCoreTest.java" "$T/VideoCatalogTest.java" \
    "$T/VideoListTest.java" "$T/PlayerBarsTest.java" "$T/PlayerStateTest.java" \
    "$T/PlayerGestureTest.java" "$T/VideoFitTest.java" "$T/AppUpdateTest.java"

echo "── Clip (이름·폴더·확장자)"
"$JDK/bin/java" -cp out com.hsh.myvideo.ClipTest
echo "── VideoFmt (시간·크기·순번·백분율 — Rust 와 같은 값)"
"$JDK/bin/java" -cp out com.hsh.myvideo.VideoFmtTest
echo "── MyVideoCore (Rust 폴백 — 정렬·찾기·이동)"
"$JDK/bin/java" -cp out com.hsh.myvideo.VideoCoreTest
echo "── VideoCatalog (목록 다듬기·폴더 묶기)"
"$JDK/bin/java" -cp out com.hsh.myvideo.VideoCatalogTest
echo "── VideoList (목록 줄 자리·스크롤)"
"$JDK/bin/java" -cp out com.hsh.myvideo.VideoListTest
echo "── PlayerBars (제어 바 두 줄 자리)"
"$JDK/bin/java" -cp out com.hsh.myvideo.PlayerBarsTest
echo "── PlayerState (배속·화면 비율·확대·이동·회전)"
"$JDK/bin/java" -cp out com.hsh.myvideo.PlayerStateTest
echo "── PlayerGesture (화면 좌/우 절반 위아래 끌기 — 소리·밝기)"
"$JDK/bin/java" -cp out com.hsh.myvideo.PlayerGestureTest
echo "── VideoFit (회전·확대·이동 때 영상 자리)"
"$JDK/bin/java" -cp out com.hsh.myvideo.VideoFitTest
echo "── AppUpdate (버전 표시·업데이트 확인)"
"$JDK/bin/java" -cp out com.hsh.myvideo.AppUpdateTest
