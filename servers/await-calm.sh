# Returns once the emulator has half of its processor left for 10 seconds in a row, or after 4 minutes. After its start, Android and Google's apps take
# all of it for a minute or so, and old web views stop for as long if they have to send audio and video then (see ROADMAP.md).
# Only for emulators, as it ends apps at the end, which on a phone would be somebody's.
case $(adb shell getprop ro.hardware | tr -d '\r') in
  ranchu | goldfish) ;;
  *) echo "await-calm.sh is only for emulators, and this isn't one" >&2; exit 1 ;;
esac
start=$(date +%s)
passed() { echo $(($(date +%s) - start)); }
# all the time the processor had so far, and how much of it was idle, in hundredths of a second
processor() { adb shell head -1 /proc/stat | tr -d '\r' | awk '{ for (i = 2; i <= 9; i++) all += $i; print all, $5 }'; }
calm=0
while [ "$calm" -lt 2 ] && [ "$(passed)" -lt 240 ]; do
  before=$(processor)
  sleep 5
  idle=$(echo "$before $(processor)" | awk '{ print ($3 > $1) ? int(($4 - $2) * 100 / ($3 - $1)) : 0 }')
  if [ "$idle" -ge 50 ]; then calm=$((calm + 1)); else calm=0; fi
  echo "The emulator's processor is $idle% idle"
done
if [ "$calm" -lt 2 ]; then
  echo "::warning::The emulator wasn't calm after $(passed) seconds, so tests with video can stop for a while"
else
  echo "Waited $(passed) seconds for the emulator to be calm"
fi
# An app of Android's that was too slow meanwhile, such as the launcher, leaves a dialog that darkens the whole screen until somebody answers it. A test that shares the screen would see that.
adb shell dumpsys window | tr -d '\r' | grep -oE 'Application (Not Responding|Error): [A-Za-z0-9_.]+' | sort -u | while read -r dialog; do
  echo "::notice::Closed a dialog: $dialog"
  # or it would read the rest of the list
  adb shell am force-stop "${dialog##* }" < /dev/null
done
