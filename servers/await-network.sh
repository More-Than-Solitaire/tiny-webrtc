# Returns once the emulator reaches this computer, where the servers are. Now and then it starts without any network, and every test would fail.
reaches() { adb shell ping -c 1 -W 1 10.0.2.2 > /dev/null 2>&1; }
for i in $(seq 90); do
  reaches && exit 0
  # turning it off and on again has it look for one
  [ $((i % 30)) = 0 ] && adb shell 'svc wifi disable; svc data disable; sleep 2; svc wifi enable; svc data enable'
  sleep 1
done
adb shell ip addr
adb shell ip route
echo '::error::The emulator has no network'
exit 1
