# Third-Party Notices

## Cresto / Glasense Overscroll

- **Authors**: Kyant & Nevoit (NevoDev/Cresto contributors)
- **Repository**: https://github.com/Nevodev/Cresto
- **Pinned revision**: `74564563a686106d76d7d9a403dd994a4fbcb6a7`
- **License**: Apache License 2.0, see [`LICENSES/Apache-2.0.txt`](LICENSES/Apache-2.0.txt)
- **Used in**: `core/designsystem/src/main/java/com/campushub/core/designsystem/Overscroll.kt`
- **Adapted through**: [mochi-compose](https://github.com/feice11/mochi-compose) (`OffsetOverscrollEffect`) and the original Cresto `OffsetOverscrollEffect`; viewport-sized exponential rubber band, reverse drag by visible distance, spring/fling handoff and `isInProgress = false`.
- **Local changes**: removed desktop wheel and pointer-gesture gating, wired into CFU-HUB's `LocalOverscrollFactory` host, and added manual placement invalidation for the Android Compose version in use.
