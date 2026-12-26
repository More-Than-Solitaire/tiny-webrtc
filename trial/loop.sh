P=org.morethansolitaire.tinywebrtc.loopback.test; mkdir -p out; adb install -g -r -t loopback/build/outputs/apk/androidTest/loopback-androidTest.apk
case "$1" in *next*) C=TwoCallsTrial#oneAfterAnother;; *two*) C=TwoCallsTrial#overlapping;; *) C=${2:-ReceiveAudioTest};; esac
END=$(( $(date +%s) + 600 )); i=0
while [ $(date +%s) -lt $END ]; do i=$((i+1)); adb logcat -G 16M; adb logcat -c
  timeout 600 adb shell am instrument -w -e class org.morethansolitaire.tinywebrtc.loopback.$C $P/androidx.test.runner.AndroidJUnitRunner > out/last.txt 2>&1
  adb logcat -d -v time > out/log.txt; adb logcat -d -s ROUND:W | grep -o "ROUND.*" | sed "s/^/  /"
  echo "run $i: $(grep -E '^OK|^Tests run|^[0-9]+\) |^java' out/last.txt | tr -d '\r' | tr '\n' ' ' | cut -c1-300)"
  grep -q "^OK" out/last.txt && [ $i -gt 1 ] || cp out/log.txt out/$i-log.txt
done | tee out/rounds.txt
