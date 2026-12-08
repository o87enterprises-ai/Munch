# Munch Plan 2: Android Core Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android project with Room database, encrypted BYOK key storage, Groq + Gemini API clients, Cloudflare backend client, and a 4-step onboarding wizard that gets the user from fresh install to configured keyboard.

**Architecture:** Single Android module (`app`). Hilt for DI. Room for local offline-first storage. Android Keystore for encrypting API keys at rest. Retrofit + OkHttp for all HTTP. Jetpack Compose for all UI. MVVM with StateFlow.

**Tech Stack:** Kotlin, Jetpack Compose, Hilt, Room, Retrofit, OkHttp, Android Keystore, `androidx.security:security-crypto`, Coroutines/Flow, JUnit4, MockK, Robolectric

**Spec:** `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`

## Global Constraints

- Min SDK: API 26 (Android 8.0)
- Package name: `com.munch.app`
- Groq base URL: `https://api.groq.com/openai/v1`
- Groq default model: `llama-3.3-70b-versatile`
- Gemini base URL: `https://generativelanguage.googleapis.com/v1beta`
- Gemini default model: `gemini-2.0-flash`
- Backend base URL: configurable via BuildConfig, default `https://munch-api.<account>.workers.dev`
- Keys stored in Android Keystore under aliases: `munch_groq_key`, `munch_gemini_key`
- Room DB name: `munch_database`
- All ViewModels emit `UiState` sealed class with `Loading`, `Success(data)`, `Error(message)`

## Review Focus

- **Keystore unavailable on emulator without hardware** — `KeystoreManager` must fall back to software-backed key on API < 28, not crash
- **Groq key validation call fails with 401** — `OnboardingViewModel` must surface `"Invalid Groq API key — check and retry"`, not a generic error
- **Network unavailable during BYOK validation** — should show `"No internet connection"`, not timeout silently
- **Room migration missing on schema change** — `MunchDatabase` must define `fallbackToDestructiveMigration()` for dev builds only
- **Backend account optional** — all flows must work if `AccountRepository.isLoggedIn()` returns false (local-only mode)

---

## File Structure

```
android/
  app/
    build.gradle.kts
    src/
      main/
        AndroidManifest.xml
        java/com/munch/app/
          MunchApplication.kt
          di/
            AppModule.kt
            NetworkModule.kt
            DatabaseModule.kt
          data/
            local/
              MunchDatabase.kt
              dao/SessionDao.kt
              dao/OutcomeDao.kt
              dao/PatternDao.kt
              entity/SessionEntity.kt
              entity/OutcomeEntity.kt
              entity/PatternEntity.kt
            remote/
              MunchApiClient.kt
              GroqClient.kt
              GeminiClient.kt
              dto/AnalysisRequest.kt
              dto/AnalysisResponse.kt
              dto/MessageDto.kt
            repository/
              KeyRepository.kt
              AccountRepository.kt
              SessionRepository.kt
            security/
              KeystoreManager.kt
          ui/
            theme/
              MunchTheme.kt
              Color.kt
              Type.kt
            onboarding/
              OnboardingActivity.kt
              OnboardingViewModel.kt
              steps/
                GroqKeyStep.kt
                GeminiKeyStep.kt
                PowerModeStep.kt
                EnableKeyboardStep.kt
            dashboard/
              DashboardActivity.kt
              DashboardViewModel.kt
              DashboardScreen.kt
            settings/
              SettingsActivity.kt
              SettingsViewModel.kt
              SettingsScreen.kt
      test/
        java/com/munch/app/
          security/KeystoreManagerTest.kt
          remote/GroqClientTest.kt
          remote/GeminiClientTest.kt
          repository/KeyRepositoryTest.kt
          repository/AccountRepositoryTest.kt
          onboarding/OnboardingViewModelTest.kt
  settings.gradle.kts
  build.gradle.kts (root)
  gradle/libs.versions.toml
```

---

### Task 1: Android Project Scaffold

**Files:**
- Create: `android/settings.gradle.kts`
- Create: `android/build.gradle.kts`
- Create: `android/gradle/libs.versions.toml`
- Create: `android/app/build.gradle.kts`
- Create: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/main/java/com/munch/app/MunchApplication.kt`
- Create: `android/app/src/main/java/com/munch/app/di/AppModule.kt`

**Interfaces:**
- Produces: compilable Android project with Hilt wired; `MunchApplication` as the base

- [ ] **Step 1: Create `gradle/libs.versions.toml`** with versions:
  - `kotlin = "1.9.22"`, `compose-bom = "2024.02.00"`, `hilt = "2.50"`, `room = "2.6.1"`, `retrofit = "2.9.0"`, `security-crypto = "1.1.0-alpha06"`, `mockk = "1.13.9"`, `robolectric = "4.11.1"`

- [ ] **Step 2: Create `app/build.gradle.kts`** with:
  - `applicationId = "com.munch.app"`, `minSdk = 26`, `targetSdk = 34`
  - Plugins: `kotlin-android`, `kotlin-kapt`, `hilt-android`, `kotlin-parcelize`
  - Dependencies: Compose BOM, Hilt, Room, Retrofit, OkHttp, security-crypto, Coroutines
  - `buildFeatures { compose = true; buildConfig = true }`
  - `BuildConfig` field: `BACKEND_BASE_URL` from `local.properties`

- [ ] **Step 3: Create `AndroidManifest.xml`** with:
  - `<application android:name=".MunchApplication">`
  - Permissions: `INTERNET`, `FOREGROUND_SERVICE`, `SYSTEM_ALERT_WINDOW`, `RECORD_AUDIO` (not used yet but declared)
  - Activities: `OnboardingActivity` (exported, launcher intent), `DashboardActivity`, `SettingsActivity`

- [ ] **Step 4: Create `MunchApplication.kt`** annotated with `@HiltAndroidApp`

- [ ] **Step 5: Sync Gradle and verify project builds**

Run: `./gradlew assembleDebug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 6: Commit**

```bash
git add android/
git commit -m "feat(android): scaffold Android project with Hilt + Compose"
```

---

### Task 2: Security — Keystore Manager

**Files:**
- Create: `android/app/src/main/java/com/munch/app/data/security/KeystoreManager.kt`
- Create: `android/app/src/test/java/com/munch/app/security/KeystoreManagerTest.kt`

**Interfaces:**
- Produces: `KeystoreManager` injectable via Hilt; `storeKey(alias, value)`, `getKey(alias): String?`, `deleteKey(alias)`, `hasKey(alias): Boolean`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `storeKey and getKey round-trips value`() {
    manager.storeKey("munch_groq_key", "sk-test-12345")
    assertEquals("sk-test-12345", manager.getKey("munch_groq_key"))
}

@Test fun `getKey returns null for missing alias`() {
    assertNull(manager.getKey("nonexistent"))
}

@Test fun `deleteKey removes value`() {
    manager.storeKey("munch_groq_key", "sk-test")
    manager.deleteKey("munch_groq_key")
    assertNull(manager.getKey("munch_groq_key"))
}

@Test fun `hasKey returns false before store`() {
    assertFalse(manager.hasKey("munch_groq_key"))
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew test`
Expected: FAIL

- [ ] **Step 3: Implement `KeystoreManager`** using `androidx.security.crypto.EncryptedSharedPreferences`

```kotlin
@Singleton
class KeystoreManager @Inject constructor(@ApplicationContext context: Context) {
    fun storeKey(alias: String, value: String)
    fun getKey(alias: String): String?
    fun deleteKey(alias: String)
    fun hasKey(alias: String): Boolean
}
```

Use `EncryptedSharedPreferences.create()` with `AES256_SIV` key encryption and `AES256_GCM` value encryption. File name: `munch_secure_prefs`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew test`
Expected: PASS

- [ ] **Step 5: Register in `AppModule.kt`** as `@Singleton` Hilt binding

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/data/security/ android/app/src/test/java/com/munch/app/security/
git commit -m "feat(android): encrypted keystore manager for BYOK key storage"
```

---

### Task 3: Room Database + DAOs

**Files:**
- Create: `data/local/MunchDatabase.kt`
- Create: `data/local/entity/SessionEntity.kt`, `OutcomeEntity.kt`, `PatternEntity.kt`
- Create: `data/local/dao/SessionDao.kt`, `OutcomeDao.kt`, `PatternDao.kt`
- Create: `di/DatabaseModule.kt`

**Interfaces:**
- Produces: `MunchDatabase` Hilt binding; DAO interfaces consumed by `SessionRepository` in Task 5

- [ ] **Step 1: Write failing test for `SessionDao.insert` and `getAll`**

```kotlin
@Test fun `insert session and retrieve it`() = runTest {
    val entity = SessionEntity(appDetected = "Tinder", chemistryScore = 78,
        interestLevel = "high", messagesAnalyzed = 12, waitRecommendedMinutes = 30)
    val id = sessionDao.insert(entity)
    val sessions = sessionDao.getAll().first()
    assertEquals(1, sessions.size)
    assertEquals(78, sessions[0].chemistryScore)
}
```

- [ ] **Step 2: Run test to verify it fails**

- [ ] **Step 3: Create entities**

`SessionEntity`: `id: Long = 0` (autoGenerate), `appDetected: String?`, `chemistryScore: Int`, `interestLevel: String`, `messagesAnalyzed: Int`, `waitRecommendedMinutes: Int`, `createdAt: Long = System.currentTimeMillis()`

`OutcomeEntity`: `id: Long = 0`, `sessionId: Long?`, `outcomeType: String`, `createdAt: Long` — no `patternKeys` field; pattern signals are derived from `AnalysisResponse` by `PatternTracker` at record time, not stored on the outcome row

`PatternEntity`: `id: Long = 0`, `patternKey: String` (unique index), `successCount: Int = 0`, `failCount: Int = 0`, `updatedAt: Long`

- [ ] **Step 4: Create DAOs** with `@Insert`, `@Query`, `@Update` as needed; return `Flow<List<T>>` for queries

- [ ] **Step 5: Create `MunchDatabase`** — `@Database(entities = [...], version = 1)`, `fallbackToDestructiveMigration()` in `Room.databaseBuilder`

- [ ] **Step 6: Create `DatabaseModule.kt`** providing `MunchDatabase` and all three DAOs as `@Singleton`

- [ ] **Step 7: Run tests to verify they pass**

- [ ] **Step 8: Commit**

```bash
git add android/app/src/main/java/com/munch/app/data/local/ android/app/src/main/java/com/munch/app/di/DatabaseModule.kt
git commit -m "feat(android): Room database with session, outcome, pattern DAOs"
```

---

### Task 4: Groq + Gemini API Clients

**Files:**
- Create: `data/remote/GroqClient.kt`
- Create: `data/remote/GeminiClient.kt`
- Create: `data/remote/dto/AnalysisRequest.kt`, `AnalysisResponse.kt`, `MessageDto.kt`
- Create: `di/NetworkModule.kt`
- Create: `test/remote/GroqClientTest.kt`, `GeminiClientTest.kt`

**Interfaces:**
- Produces:
  - `GroqClient.generateAnalysis(messages: List<MessageDto>, systemPrompt: String, apiKey: String): Result<AnalysisResponse>`
  - `GroqClient.validateKey(apiKey: String): Boolean`
  - `GeminiClient.extractMessages(imageBytes: ByteArray, apiKey: String): Result<List<MessageDto>>`
  - `GeminiClient.validateKey(apiKey: String): Boolean`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `GroqClient validateKey returns false for invalid key`() = runTest {
    val client = GroqClient(mockOkHttpClient)
    // mock 401 response
    assertFalse(client.validateKey("invalid-key"))
}

@Test fun `GroqClient generateAnalysis parses response`() = runTest {
    // mock valid Groq response JSON
    val result = client.generateAnalysis(messages, systemPrompt, "valid-key")
    assertTrue(result.isSuccess)
    assertEquals(78, result.getOrThrow().chemistryScore)
}

@Test fun `GeminiClient validateKey returns true for valid key`() = runTest {
    // mock 200 response
    assertTrue(client.validateKey("valid-key"))
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Define DTOs**

```kotlin
data class MessageDto(val sender: String, val content: String, val timestamp: String?)
data class AnalysisResponse(
    val chemistryScore: Int,       // 0–100
    val interestLevel: String,     // "low" | "medium" | "high"
    val signals: List<String>,
    val suggestions: List<String>, // exactly 3
    val recommendedWaitMinutes: Int,
    val tip: String
)
```

- [ ] **Step 4: Implement `GroqClient`** using OkHttp directly (not Retrofit — simpler for BYOK key injection per-call)

- POST to `https://api.groq.com/openai/v1/chat/completions`
- Model: `llama-3.3-70b-versatile`
- Parse `choices[0].message.content` as JSON into `AnalysisResponse`
- `validateKey`: POST minimal request, check status code (200 = valid, 401 = invalid)

- [ ] **Step 5: Implement `GeminiClient`** 

- POST to `https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key={apiKey}`
- Include image as base64 in `inlineData` part
- Parse response into `List<MessageDto>`
- `validateKey`: GET model info endpoint, check 200 vs 400/403

- [ ] **Step 6: Create `NetworkModule.kt`** providing `OkHttpClient` with 30s timeout as `@Singleton`

- [ ] **Step 7: Run tests to verify they pass**

- [ ] **Step 8: Commit**

```bash
git add android/app/src/main/java/com/munch/app/data/remote/ android/app/src/main/java/com/munch/app/di/NetworkModule.kt android/app/src/test/java/com/munch/app/remote/
git commit -m "feat(android): Groq and Gemini API clients with key validation"
```

---

### Task 5: Repositories + Key Repository

**Files:**
- Create: `data/repository/KeyRepository.kt`
- Create: `data/repository/AccountRepository.kt`
- Create: `data/repository/SessionRepository.kt`
- Create: `test/repository/KeyRepositoryTest.kt`, `AccountRepositoryTest.kt`

**Interfaces:**
- Produces:
  - `KeyRepository.saveGroqKey(key)`, `getGroqKey(): String?`, `saveGeminiKey(key)`, `getGeminiKey(): String?`, `hasAllKeys(): Boolean`
  - `AccountRepository.login(email, password): Result<Unit>`, `isLoggedIn(): Boolean`, `syncSession(session: SessionEntity)`, `syncOutcome(outcomeType: String, sessionId: Long?)`
  - `SessionRepository.saveLocally(session): Long`, `getRecent(limit): Flow<List<SessionEntity>>`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `KeyRepository hasAllKeys returns false with no keys`() {
    assertFalse(repo.hasAllKeys())
}

@Test fun `KeyRepository hasAllKeys returns true after both keys saved`() {
    repo.saveGroqKey("sk-groq-test")
    repo.saveGeminiKey("sk-gemini-test")
    assertTrue(repo.hasAllKeys())
}

@Test fun `AccountRepository isLoggedIn false on fresh install`() {
    assertFalse(accountRepo.isLoggedIn())
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `KeyRepository`** — wraps `KeystoreManager` with named aliases `munch_groq_key` and `munch_gemini_key`

- [ ] **Step 4: Implement `AccountRepository`** — calls `MunchApiClient` for login/register; stores JWT in `KeystoreManager` under alias `munch_jwt`; `isLoggedIn()` checks alias exists and token not expired

- [ ] **Step 5: Implement `SessionRepository`** — `saveLocally` inserts to Room; if `AccountRepository.isLoggedIn()`, also calls `MunchApiClient.syncSession()` (fire-and-forget, never fails the local save)

- [ ] **Step 6: Run tests to verify they pass**

- [ ] **Step 7: Commit**

```bash
git add android/app/src/main/java/com/munch/app/data/repository/ android/app/src/test/java/com/munch/app/repository/
git commit -m "feat(android): key, account, and session repositories"
```

---

### Task 6: BYOK Onboarding Wizard

**Files:**
- Create: `ui/onboarding/OnboardingActivity.kt`
- Create: `ui/onboarding/OnboardingViewModel.kt`
- Create: `ui/onboarding/steps/GroqKeyStep.kt`
- Create: `ui/onboarding/steps/GeminiKeyStep.kt`
- Create: `ui/onboarding/steps/PowerModeStep.kt`
- Create: `ui/onboarding/steps/EnableKeyboardStep.kt`
- Create: `test/onboarding/OnboardingViewModelTest.kt`

**Interfaces:**
- Consumes: `KeyRepository`, `GroqClient.validateKey`, `GeminiClient.validateKey`
- Produces: Completed onboarding flow that saves both keys and navigates to `DashboardActivity`

- [ ] **Step 1: Write failing tests for `OnboardingViewModel`**

```kotlin
@Test fun `validateGroqKey emits Error for invalid key`() = runTest {
    coEvery { groqClient.validateKey("bad") } returns false
    viewModel.validateGroqKey("bad")
    val state = viewModel.groqKeyState.first { it !is UiState.Loading }
    assertTrue(state is UiState.Error)
    assertEquals("Invalid Groq API key — check and retry", (state as UiState.Error).message)
}

@Test fun `validateGroqKey emits Success and saves key for valid key`() = runTest {
    coEvery { groqClient.validateKey("sk-valid") } returns true
    viewModel.validateGroqKey("sk-valid")
    val state = viewModel.groqKeyState.first { it !is UiState.Loading }
    assertTrue(state is UiState.Success)
    verify { keyRepository.saveGroqKey("sk-valid") }
}

@Test fun `canProceedToKeyboard is true only after both keys validated`() = runTest {
    // validate groq only → false; validate both → true
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `OnboardingViewModel`**

```kotlin
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val keyRepository: KeyRepository,
    private val groqClient: GroqClient,
    private val geminiClient: GeminiClient
) : ViewModel() {
    val groqKeyState: StateFlow<UiState<Unit>>
    val geminiKeyState: StateFlow<UiState<Unit>>
    val canProceedToKeyboard: StateFlow<Boolean>
    fun validateGroqKey(key: String)
    fun validateGeminiKey(key: String)
    fun skipPowerMode()
    fun onOnboardingComplete()
}
```

- [ ] **Step 4: Implement step Composables**

Each step takes `onNext: () -> Unit`, `onBack: () -> Unit`. UI copy exact from spec:
- `GroqKeyStep`: "Groq is free and powers your reply suggestions — takes 2 minutes"; link button "Open Groq.com" → `Intent(ACTION_VIEW, Uri.parse("https://console.groq.com"))`; paste field; "Validating…" state; "Invalid Groq API key — check and retry" error state
- `GeminiKeyStep`: same pattern for `https://aistudio.google.com`
- `PowerModeStep`: explain accessibility, "Enable Later" and "Enable Power Mode" buttons
- `EnableKeyboardStep`: deep link button → `Settings.ACTION_INPUT_METHOD_SETTINGS`; "Done" button enabled when `Settings.Secure.getString(INPUT_METHOD_SETTINGS)` contains package name

- [ ] **Step 5: Run tests to verify they pass**

- [ ] **Step 6: Wire `OnboardingActivity`** — Compose `HorizontalPager` across 4 steps; skip to `DashboardActivity` on complete; on relaunch if `keyRepository.hasAllKeys()` skip directly to `DashboardActivity`

- [ ] **Step 7: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ui/onboarding/ android/app/src/test/java/com/munch/app/onboarding/
git commit -m "feat(android): BYOK onboarding wizard — Groq + Gemini key setup"
```

---

### Task 7: Dashboard Screen

**Files:**
- Create: `ui/dashboard/DashboardActivity.kt`
- Create: `ui/dashboard/DashboardViewModel.kt`
- Create: `ui/dashboard/DashboardScreen.kt`
- Create: `ui/theme/MunchTheme.kt`, `Color.kt`, `Type.kt`

**Interfaces:**
- Consumes: `SessionRepository.getRecent()`, `AccountRepository.isLoggedIn()`
- Produces: Visible dashboard showing recent sessions and grade placeholder

- [ ] **Step 1: Create `MunchTheme`** — dark theme, primary color `#E94057` (Munch red), background `#1A1A2E`

- [ ] **Step 2: Implement `DashboardViewModel`**

```kotlin
@HiltViewModel
class DashboardViewModel @Inject constructor(
    private val sessionRepository: SessionRepository,
    private val accountRepository: AccountRepository
) : ViewModel() {
    val recentSessions: StateFlow<List<SessionEntity>>
    val isLoggedIn: StateFlow<Boolean>
}
```

- [ ] **Step 3: Implement `DashboardScreen` Composable** showing:
  - Grade card (placeholder "— / 100" until Plan 4 wires it)
  - Recent sessions list (empty state: "Open a dating app and tap Analyze on the Munch keyboard")
  - Bottom nav: Dashboard, History, Patterns, Settings icons

- [ ] **Step 4: Wire `DashboardActivity`** with Hilt + Compose setContent

- [ ] **Step 5: Build and manually verify on emulator**

Run: `./gradlew assembleDebug && adb install app/build/outputs/apk/debug/app-debug.apk`
Expected: app launches, onboarding appears, completing it shows dashboard

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ui/
git commit -m "feat(android): dashboard screen with theme, session list, nav"
```
