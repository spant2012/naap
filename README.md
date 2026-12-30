# Naap (नाप)

A measuring tape for your phone. It works offline and can be installed from Chrome.

- **Live AR** (Chrome on Android phones with Google Play Services for AR): measure length with angles, area, height and whole rooms (floor area, wall area and volume). Board mode finds the 4th corner of a board from 3 taps and checks it is square. Points wait for a steady reading, Naap keeps hold of a surface through short tracking gaps (and uses the phone's depth sensor where it has one), says why a surface was lost, and can be calibrated once with an A4 sheet.
- **Photo mode** (any phone): put an A4 sheet or a bank card flat on the wall, board or floor, take a photo, line up its 4 corners, then drag lines over what you want to measure. Points snap to sharp corners, and each length shows its likely error.
- **Level**: a spirit level for hanging boards straight.
- **Saved measurements** with names, notes, search, sharing and CSV export, plus a paint and tile planner for measured rooms.

AR readings are usually within 1 to 2 cm per metre. Photo mode is only correct for things on the same flat surface as the sheet.

Everything stays on the phone. No account, no internet needed after the first visit.

## Files

`index.html` is the whole app. `sw.js` keeps it working offline (bump `VERSION` on each update). `manifest.webmanifest` and the icons make it installable. The Manrope font in `fonts/` is under the SIL Open Font License.

## Native apps

`apps/android` is the Android app (Kotlin, ARCore). It finds floors and walls with the normal camera, so a depth sensor is not needed; depth from motion is used where the phone supports it. Modes: Length, Area, Height, Board, with a saved list.

`apps/ios` is the iPhone app (SwiftUI, ARKit). Same modes; on LiDAR iPhones (Pro models) points snap to the live 3D mesh and a whole-room scan (Apple RoomPlan) gives floor area, wall area, height and volume.

Every push builds both in GitHub Actions ("Build apps"). The Android build is put on the Releases page as Naap.apk: https://github.com/spant2012/naap/releases/latest/download/Naap.apk The iPhone build is a compile check only; installing it needs a Mac with Xcode (`brew install xcodegen && cd apps/ios && xcodegen generate`, then open `Naap.xcodeproj`).

## Android changes

- 1.4: points prefer mapped floors and walls over loose feature points; corner snapping searches a smaller area and moves a point 8 cm at most; photo zoom no longer jumps back; automatic checks for lengths, areas, heights, photo scale and corner finding run on every build.
- 1.3: snap to corners.
- 1.2: home screen, tour, tape with ticks, magnifier, sounds, Box, Distance, photos, PDF report, backup, Nepali land units.
