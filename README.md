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
