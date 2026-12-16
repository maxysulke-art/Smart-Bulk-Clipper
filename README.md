# Smart Bulk Clipper
Standalone Android app for parsing timestamped creator-authorized video clips and preparing 9:16 exports.
Batch example:
```
https://youtube.com/watch?v=VIDEO_ID 00:12-00:18 MUTE
https://youtu.be/VIDEO_ID?si=token 01:02-01:08 KEEP
```
Audio defaults to MUTE. Duplicate video IDs are collapsed for source fetching. Build with `./gradlew testDebugUnitTest assembleDebug`.
