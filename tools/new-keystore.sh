#!/bin/sh
# 새 키스토어를 만들고 비밀번호를 app/.kspass (git 제외) 에 둔다.
#   sh tools/new-keystore.sh [비밀번호]
# 비밀번호를 주지 않으면 무작위로 만든다. 이미 키스토어가 있으면 아무것도 하지 않는다.
set -eu
cd "$(dirname "$0")/.."
JDK=${JAVA_HOME:-}
if [ -z "$JDK" ] || [ ! -x "$JDK/bin/keytool" ]; then
    for c in /workspace/toolchain/jdk-17.0.21+9 /workspace/jdk/jdk-17.0.21.1+2 /workspace/toolchain/jdk17; do
        if [ -x "$c/bin/keytool" ]; then JDK=$c; break; fi
    done
fi
KS=app/myvideo.keystore
PASS_FILE=app/.kspass

if [ -f "$KS" ]; then
    echo "이미 있습니다: $KS — 그대로 씁니다(덮어쓰지 않습니다)."
    [ -f "$PASS_FILE" ] || echo "!! $PASS_FILE 이 없습니다. 비밀번호를 MYVIDEO_KS_PASS 로 넘기세요."
    exit 0
fi

PASS=${1:-}
if [ -z "$PASS" ]; then
    PASS=$(head -c 18 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-20)
fi

"$JDK/bin/keytool" -genkeypair -keystore "$KS" -alias myvideo \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" \
    -dname "CN=MyVideo Player, OU=MyVideo, O=HSH88888, L=Dongtan, ST=Gyeonggi, C=KR"

umask 077
printf '%s' "$PASS" > "$PASS_FILE"
chmod 600 "$PASS_FILE"
echo "새 키스토어: $KS"
echo "비밀번호는 $PASS_FILE 에 두었습니다 (git 에 올리지 않음)."
echo "이 키스토어를 잃으면 이후 업데이트를 같은 앱으로 덮어 설치할 수 없습니다 — 잘 보관하세요."
