# Runs the command that follows, such as a Gradle task with tests, and prints the name of each test in the emulator as it starts: Gradle only names those that failed, once all are through, so a job
# that gets stuck wouldn't say where.
adb logcat -v time -T 1 -s TestRunner:I 2> /dev/null | grep --line-buffered -oE 'started: .*' &
names=$!
"$@"
code=$?
# or the step waits for it
kill "$names" 2> /dev/null
exit "$code"
