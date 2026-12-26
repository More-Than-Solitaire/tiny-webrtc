P=org.morethansolitaire.tinywebrtc.compat.test; mkdir -p out
adb install -g -r -t tiny-webrtc-compat/build/outputs/apk/androidTest/debug/tiny-webrtc-compat-debug-androidTest.apk
case "$1" in *lost*) C=org.webrtc.AudioTest#trialLost;; *crash*) C=org.webrtc.AudioTest#trialCrash;; *other*) C=org.webrtc.AudioTest#trialOther;; *next*) C=org.webrtc.AudioTest#trialNext;; *whole*) C=org.webrtc.AudioTest;; esac
L=; case "$1" in *load4*) L="1 2 3 4";; *load8*) L="1 2 3 4 5 6 7 8";; esac
[ -n "$L" ] && { adb shell "for k in $L; do (while :; do :; done) & done; wait" > /dev/null 2>&1 & }
END=$(( $(date +%s) + ${SECONDS_:-600} )); i=0
while [ $(date +%s) -lt $END ]; do i=$((i+1)); adb logcat -G 16M; adb logcat -c
  timeout 600 adb shell am instrument -w -e class $C $P/androidx.test.runner.AndroidJUnitRunner > out/last.txt 2>&1
  adb logcat -d -v time > out/log.txt; adb logcat -d -s ROUND:W | grep -o "ROUND.*" | sed "s/^/  /"
  echo "run $i: $(grep -E '^OK|^Tests run|^[0-9]+\) |^java|^org.junit' out/last.txt | tr -d '\r' | tr '\n' ' ' | cut -c1-300)"
  grep -q "^OK" out/last.txt && [ $i -gt 1 ] || cp out/log.txt out/$i-log.txt
done | tee out/rounds.txt
