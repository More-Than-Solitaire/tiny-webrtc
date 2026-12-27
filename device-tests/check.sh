#!/bin/sh
# Fails if a test could give an app a permission or see the whole screen by itself, or a script could, past what device-tests/src/GuardedRunner.kt allows. Run it in the project's folder.
found=$(git grep -nE 'grantRuntimePermission|GrantPermissionRule|PermissionRequester|adoptShellPermissionIdentity|pm grant|install[^|;]* -[a-z]*g( |$)|--grant|appops set |PROJECT_MEDIA|takeScreenshot|screencap|screenrecord' -- \
  '*.kt' '*.java' '*.kts' '*.sh' '*.yml' '*.mjs' '*.swift' ':!device-tests/')
[ -z "$found" ] && exit 0
echo "$found"
echo "The camera, microphone and screen of a real device are somebody's. Use the functions of device-tests/src/GuardedRunner.kt, which only work in an emulator."
exit 1
