# Munch Plan 2: Android Core

**Revised 2026-12-08.** Pure Kotlin `core` module holds every rule so it can be tested without a device. No Hilt, Room, Retrofit or Compose.

**Spec:** `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`  
**Toolchain:** JDK 21, Gradle 8.11.1, AGP 8.7.3, Kotlin 2.0.21, compileSdk 35, minSdk 26.

Test: `cd android; .\gradlew.bat :core:test`  
Build: `cd android; .\gradlew.bat :app:assembleDebug`

- [x] Project scaffold (`core`, `app`)
- [x] `Tier` table, daily quota, history retention
- [x] Prompts and reply parsing, gated by tier
- [x] Groq client (`openai/gpt-oss-120b`)
- [x] Encrypted key storage, local JSON history
- [x] Setup screen: Groq key, enable keyboard, conversation names, debug tier picker
- [ ] Guided key wizard with in-app walkthrough
- [ ] Gemini key step (with Plan 3 screenshot work)
