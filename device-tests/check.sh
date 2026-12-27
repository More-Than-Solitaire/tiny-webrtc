#!/bin/sh
# Fails if a test could give an app a permission by itself, or a script could while it installs one, past what device-tests/src/GuardedRunner.kt allows. Run it in the project's folder.
found=$(git grep -nE 'grantRuntimePermission|GrantPermissionRule|PermissionRequester|adoptShellPermissionIdentity|pm grant|install[^|;]* -[a-z]*g( |$)|--grant|appops set [^"]*(CAMERA|RECORD_AUDIO)' -- \
  '*.kt' '*.java' '*.kts' '*.sh' '*.yml' '*.mjs' '*.swift' ':!device-tests/')
[ -z "$found" ] && exit 0
echo "$found"
echo "The camera and microphone of a real device are somebody's. Use allow() of device-tests/src/GuardedRunner.kt, which only works in an emulator."
exit 1
