# Munch Plan 3: Android Keyboard + Overlay Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The core Munch product — a custom Android keyboard (IME) with an Analyze button that captures a screenshot, calls the AI pipeline, and shows a floating overlay with chemistry score, 3 drafted replies, a tip, and a reply timer that locks the send button.

**Architecture:** `MunchIMEService` (InputMethodService) renders the keyboard via Compose. Tapping Analyze binds to `LocalAIService` (bound Service) which runs the screenshot → Gemini → Groq pipeline. Results are broadcast to `OverlayService` (WindowManager) which draws the floating panel. `TimerState` manages cooldown; `ReplyScheduler` handles deferred sends.

**Tech Stack:** Kotlin, `InputMethodService`, `WindowManager`, `MediaProjection`, Jetpack Compose, Hilt, Coroutines, `AlarmManager`, Upstash QStash (HTTP, for >4hr schedules), FCM

**Spec:** `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`

## Global Constraints

- Keyboard strip height: 48dp action row + standard key rows
- Action buttons (exact labels): "🔍 Analyze", "⏱ {mm:ss}", "✍ Draft", "📊 Grade"
- Overlay window type: `WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY` (requires `SYSTEM_ALERT_WINDOW`)
- Send lockout override dialog copy (exact): "Reply now? This may hurt your odds."
- Default reply timer: 30 minutes
- Screenshot capture requires `MediaProjection` permission — prompt user the first time Analyze is tapped
- Analysis system prompt persona: male user, female target — "She asked…", "her energy"
- Suggested replies: always exactly 3 from Groq response
- Overlay dismiss: swipe down or tap outside the panel

## Review Focus

- **`MediaProjection` permission denied** — Analyze should show inline keyboard message "Screenshot permission needed" with a retry button, not crash
- **Groq quota exhausted (429)** — overlay should show "AI quota reached for today — paste her messages manually" with a text input fallback
- **`SYSTEM_ALERT_WINDOW` not granted** — `OverlayService.show()` must check permission before `addView` and direct user to Settings if missing
- **User taps "USE THIS" while keyboard is dismissed** — `insertText` via `InputConnection` must check `currentInputConnection != null`
- **App rotates during overlay** — `WindowManager` params must handle both orientations without overlay disappearing

---

## File Structure

```
android/app/src/main/java/com/munch/app/
  keyboard/
    MunchIMEService.kt       — InputMethodService subclass
    KeyboardView.kt          — Compose keyboard UI
    TimerState.kt            — reply cooldown state machine
  overlay/
    OverlayService.kt        — WindowManager floating panel service
    OverlayView.kt           — Compose overlay panel UI
    OverlayBroadcast.kt      — LocalBroadcastManager constants + intents
  ai/
    LocalAIService.kt        — bound Service coordinating the pipeline
    ScreenCaptureManager.kt  — MediaProjection screenshot helper
    MessageExtractor.kt      — calls GeminiClient, parses MessageDto list
    AnalysisEngine.kt        — calls GroqClient, builds AnalysisResponse
    PromptStore.kt           — loads/saves system prompts from SharedPreferences
  scheduler/
    ReplyScheduler.kt        — AlarmManager + QStash scheduling
    ScheduledReply.kt        — data class for a pending reply

android/app/src/test/java/com/munch/app/
  keyboard/TimerStateTest.kt
  ai/MessageExtractorTest.kt
  ai/AnalysisEngineTest.kt
  scheduler/ReplySchedulerTest.kt
```

---

### Task 1: TimerState — Reply Cooldown Logic

**Files:**
- Create: `keyboard/TimerState.kt`
- Create: `test/keyboard/TimerStateTest.kt`

**Interfaces:**
- Produces: `TimerState` class; `start(durationMs)`, `cancel()`, `override()`, `remaining: StateFlow<Long>`, `isLocked: StateFlow<Boolean>`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `isLocked is false before start`() {
    assertFalse(timerState.isLocked.value)
}

@Test fun `isLocked is true immediately after start`() {
    timerState.start(30 * 60 * 1000L)
    assertTrue(timerState.isLocked.value)
}

@Test fun `cancel unlocks immediately`() {
    timerState.start(30 * 60 * 1000L)
    timerState.cancel()
    assertFalse(timerState.isLocked.value)
}

@Test fun `override unlocks and sets overrideUsed flag`() {
    timerState.start(30 * 60 * 1000L)
    timerState.override()
    assertFalse(timerState.isLocked.value)
    assertTrue(timerState.overrideUsed.value)
}

@Test fun `remaining counts down from duration`() = runTest {
    timerState.start(2000L)
    delay(1000L)
    assertTrue(timerState.remaining.value < 2000L)
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `TimerState`** as a `ViewModel`-independent class using `CoroutineScope` + `CountDownTimer`

```kotlin
class TimerState(private val scope: CoroutineScope) {
    val remaining: StateFlow<Long>
    val isLocked: StateFlow<Boolean>
    val overrideUsed: StateFlow<Boolean>
    fun start(durationMs: Long)
    fun cancel()
    fun override()
}
```

- [ ] **Step 4: Run tests to verify they pass**

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/munch/app/keyboard/TimerState.kt android/app/src/test/java/com/munch/app/keyboard/TimerStateTest.kt
git commit -m "feat(keyboard): reply cooldown TimerState with lock/override"
```

---

### Task 2: Prompt Store

**Files:**
- Create: `ai/PromptStore.kt`

**Interfaces:**
- Produces: `PromptStore.getAnalysisPrompt(): String`, `getDraftPrompt(): String`, `getOpenerPrompt(): String`, `setAnalysisPrompt(p: String)`, `reset()`

- [ ] **Step 1: Implement `PromptStore`** storing prompts in `SharedPreferences` under keys `prompt_analysis`, `prompt_draft`, `prompt_opener`

Default analysis system prompt (exact copy):
```
You are an elite dating coach helping a man text women. Your style is confident, playful, and direct. 
Analyze the conversation and return a JSON object with these exact fields:
- chemistryScore: integer 0-100 (overall connection level)
- interestLevel: "low" | "medium" | "high" (her interest in him)
- signals: array of 2-4 strings describing what you observed (e.g. "She asked two questions")
- suggestions: array of exactly 3 reply strings he could send, ordered best-to-worst
- recommendedWaitMinutes: integer — how long he should wait before replying
- tip: single coaching insight string (1-2 sentences, specific to this conversation)
Return ONLY valid JSON. No markdown, no explanation.
```

Default draft prompt: same persona, ask for 3 reply variations for the given context.

Default opener prompt: opener generation persona from spec Component 3 section.

- [ ] **Step 2: Write one test**

```kotlin
@Test fun `reset restores default analysis prompt`() {
    store.setAnalysisPrompt("custom")
    store.reset()
    assertTrue(store.getAnalysisPrompt().contains("chemistryScore"))
}
```

- [ ] **Step 3: Run test to verify it passes**

- [ ] **Step 4: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ai/PromptStore.kt
git commit -m "feat(ai): prompt store with editable system prompts and defaults"
```

---

### Task 3: Screenshot + Message Extraction

**Files:**
- Create: `ai/ScreenCaptureManager.kt`
- Create: `ai/MessageExtractor.kt`
- Create: `test/ai/MessageExtractorTest.kt`

**Interfaces:**
- Consumes: `GeminiClient.extractMessages`, `KeyRepository.getGeminiKey()`
- Produces:
  - `ScreenCaptureManager.captureScreen(activity: Activity): ByteArray?` (requires MediaProjection intent result)
  - `ScreenCaptureManager.requestPermission(activity: Activity)` — fires `startActivityForResult` with `MediaProjectionManager.createScreenCaptureIntent()`
  - `MessageExtractor.extract(imageBytes: ByteArray): Result<List<MessageDto>>`

- [ ] **Step 1: Write failing tests for `MessageExtractor`**

```kotlin
@Test fun `extract returns messages from successful Gemini response`() = runTest {
    coEvery { geminiClient.extractMessages(any(), any()) } returns Result.success(
        listOf(MessageDto("user", "Hey!", null), MessageDto("woman", "Hi! How are you?", null))
    )
    val result = extractor.extract(ByteArray(0))
    assertTrue(result.isSuccess)
    assertEquals(2, result.getOrThrow().size)
    assertEquals("woman", result.getOrThrow()[1].sender)
}

@Test fun `extract returns failure when Gemini key missing`() = runTest {
    every { keyRepository.getGeminiKey() } returns null
    val result = extractor.extract(ByteArray(0))
    assertTrue(result.isFailure)
    assertEquals("Gemini key not configured", result.exceptionOrNull()?.message)
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `MessageExtractor`**

```kotlin
class MessageExtractor @Inject constructor(
    private val geminiClient: GeminiClient,
    private val keyRepository: KeyRepository
) {
    suspend fun extract(imageBytes: ByteArray): Result<List<MessageDto>>
}
```

Returns `Result.failure(Exception("Gemini key not configured"))` if key missing. Passes image to `GeminiClient.extractMessages`. On 429 quota error: `Result.failure(QuotaExceededException())`.

- [ ] **Step 4: Implement `ScreenCaptureManager`**

```kotlin
class ScreenCaptureManager @Inject constructor(@ApplicationContext val context: Context) {
    fun requestPermission(activity: Activity)
    fun onPermissionResult(resultCode: Int, data: Intent?)
    suspend fun captureScreen(): ByteArray?  // returns null if permission not granted
}
```

Uses `MediaProjectionManager`. Compresses captured bitmap to JPEG at 80% quality. Max 1920px on longest side (resize if larger).

- [ ] **Step 5: Run tests to verify they pass**

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ai/ScreenCaptureManager.kt android/app/src/main/java/com/munch/app/ai/MessageExtractor.kt android/app/src/test/java/com/munch/app/ai/MessageExtractorTest.kt
git commit -m "feat(ai): screenshot capture and Gemini message extraction"
```

---

### Task 4: Analysis Engine

**Files:**
- Create: `ai/AnalysisEngine.kt`
- Create: `test/ai/AnalysisEngineTest.kt`

**Interfaces:**
- Consumes: `GroqClient.generateAnalysis`, `KeyRepository.getGroqKey()`, `PromptStore.getAnalysisPrompt()`, `List<MessageDto>`
- Produces: `AnalysisEngine.analyze(messages: List<MessageDto>): Result<AnalysisResponse>`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `analyze returns AnalysisResponse on success`() = runTest {
    val mockResponse = AnalysisResponse(78, "high", listOf("She asked two questions"),
        listOf("Reply A", "Reply B", "Reply C"), 30, "She's investing — stay playful.")
    coEvery { groqClient.generateAnalysis(any(), any(), any()) } returns Result.success(mockResponse)
    val result = engine.analyze(messages)
    assertTrue(result.isSuccess)
    assertEquals(78, result.getOrThrow().chemistryScore)
    assertEquals(3, result.getOrThrow().suggestions.size)
}

@Test fun `analyze returns failure when Groq key missing`() = runTest {
    every { keyRepository.getGroqKey() } returns null
    val result = engine.analyze(messages)
    assertTrue(result.isFailure)
    assertEquals("Groq key not configured", result.exceptionOrNull()?.message)
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `AnalysisEngine`**

```kotlin
class AnalysisEngine @Inject constructor(
    private val groqClient: GroqClient,
    private val keyRepository: KeyRepository,
    private val promptStore: PromptStore
) {
    suspend fun analyze(messages: List<MessageDto>): Result<AnalysisResponse>
}
```

Builds user prompt: "Conversation:\n" + messages formatted as `"{sender}: {content}\n"`. Calls `GroqClient.generateAnalysis` with analysis system prompt and user key. On 429: `Result.failure(QuotaExceededException())`.

- [ ] **Step 4: Run tests to verify they pass**

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ai/AnalysisEngine.kt android/app/src/test/java/com/munch/app/ai/AnalysisEngineTest.kt
git commit -m "feat(ai): Groq analysis engine — chemistry score + drafted replies"
```

---

### Task 5: LocalAIService — Pipeline Coordinator

**Files:**
- Create: `ai/LocalAIService.kt`
- Modify: `AndroidManifest.xml` (declare service)

**Interfaces:**
- Consumes: `ScreenCaptureManager`, `MessageExtractor`, `AnalysisEngine`, `SessionRepository`
- Produces: `LocalAIService` bound service; `runAnalysis(): Flow<AnalysisState>`; broadcasts result via `OverlayBroadcast.ACTION_SHOW_RESULT`

```kotlin
sealed class AnalysisState {
    object Capturing : AnalysisState()
    object Extracting : AnalysisState()
    object Analyzing : AnalysisState()
    data class Success(val result: AnalysisResponse) : AnalysisState()
    data class Error(val message: String, val type: ErrorType) : AnalysisState()
}

enum class ErrorType { NO_SCREENSHOT_PERMISSION, NO_GROQ_KEY, NO_GEMINI_KEY, QUOTA_EXCEEDED, NETWORK, UNKNOWN }
```

- [ ] **Step 1: Implement `LocalAIService`** as `Service` with `Binder`

```kotlin
@AndroidEntryPoint
class LocalAIService : Service() {
    fun runAnalysis(): Flow<AnalysisState>
    fun runDraftOnly(messages: List<MessageDto>): Flow<AnalysisState>
}
```

Pipeline sequence:
1. Emit `Capturing` → `screenCaptureManager.captureScreen()` — if null emit `Error(NO_SCREENSHOT_PERMISSION)`
2. Emit `Extracting` → `messageExtractor.extract(bytes)` — on failure emit appropriate `Error`
3. Emit `Analyzing` → `analysisEngine.analyze(messages)` — on failure emit `Error`
4. On success: `sessionRepository.saveLocally(session)`, emit `Success(result)`, broadcast `OverlayBroadcast.ACTION_SHOW_RESULT` with result as parcelable extra

- [ ] **Step 2: Declare in `AndroidManifest.xml`**

```xml
<service android:name=".ai.LocalAIService"
         android:exported="false"
         android:foregroundServiceType="dataSync" />
```

- [ ] **Step 3: Create `OverlayBroadcast.kt`** with constants

```kotlin
object OverlayBroadcast {
    const val ACTION_SHOW_RESULT = "com.munch.app.SHOW_RESULT"
    const val ACTION_DISMISS = "com.munch.app.DISMISS"
    const val ACTION_INSERT_TEXT = "com.munch.app.INSERT_TEXT"   // sent by OverlayView → received by MunchIMEService
    const val EXTRA_RESULT = "result"
    const val EXTRA_TEXT = "text"
}
```

- [ ] **Step 4: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ai/LocalAIService.kt android/app/src/main/java/com/munch/app/overlay/OverlayBroadcast.kt
git commit -m "feat(ai): LocalAIService pipeline — capture → extract → analyze → broadcast"
```

---

### Task 6: Overlay Service + Panel UI

**Files:**
- Create: `overlay/OverlayService.kt`
- Create: `overlay/OverlayView.kt`
- Modify: `AndroidManifest.xml` (declare service, `SYSTEM_ALERT_WINDOW` permission)

**Interfaces:**
- Consumes: `AnalysisResponse` (from broadcast extra), `TimerState`
- Produces: Floating panel rendered via WindowManager; `OverlayService.show(result)`, `dismiss()`

- [ ] **Step 1: Add `SYSTEM_ALERT_WINDOW` permission to `AndroidManifest.xml`** and declare `OverlayService`

- [ ] **Step 2: Implement `OverlayService`**

```kotlin
@AndroidEntryPoint
class OverlayService : Service() {
    fun show(result: AnalysisResponse)
    fun dismiss()
    private fun checkOverlayPermission(): Boolean  // Settings.canDrawOverlays(context)
}
```

On `show()`: if `!checkOverlayPermission()` → send notification directing to `Settings.ACTION_MANAGE_OVERLAY_PERMISSION`, return. Otherwise `windowManager.addView(composeView, layoutParams)`.

`LayoutParams`: `TYPE_APPLICATION_OVERLAY`, `FLAG_NOT_FOCUSABLE or FLAG_WATCH_OUTSIDE_TOUCH`, width `MATCH_PARENT`, height `WRAP_CONTENT`, gravity `BOTTOM`.

- [ ] **Step 3: Implement `OverlayView` Composable** matching the panel layout from spec Component 2:

```kotlin
@Composable
fun OverlayPanel(
    result: AnalysisResponse,
    timerState: TimerState,
    onUseReply: (String) -> Unit,
    onScheduleReply: (String) -> Unit,
    onSetTimer: (Int) -> Unit,
    onDismiss: () -> Unit
)
```

Sections (in order):
1. Header: app name detected + "✕" dismiss button
2. Score bars: Chemistry (chemistryScore/100) and Interest (mapped from interestLevel: low=30, medium=60, high=85)
3. Tip text from `result.tip`
4. "SUGGESTED REPLIES" header + 3 cards, each with reply text + "[USE THIS ✓]" / "[USE]" button
5. Timer row: "⏱ Recommended wait: {recommendedWaitMinutes} min" + [SET] button
6. Schedule row: "📅 Schedule reply" + [SCHED] button

- [ ] **Step 4: Wire `onUseReply`** — calls back to `MunchIMEService` via `LocalBroadcastManager` with `OverlayBroadcast.ACTION_INSERT_TEXT`; IME receives it and calls `currentInputConnection?.commitText(text, 1)`

- [ ] **Step 5: Manually test overlay on device**

Install debug APK, open keyboard in any text field, tap Analyze, grant screenshot permission, verify overlay appears and "USE THIS" inserts text.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/overlay/
git commit -m "feat(overlay): WindowManager floating panel with analysis results"
```

---

### Task 7: IME Keyboard Service

**Files:**
- Create: `keyboard/MunchIMEService.kt`
- Create: `keyboard/KeyboardView.kt`
- Modify: `AndroidManifest.xml` (declare IME service + method)
- Create: `res/xml/method.xml`

**Interfaces:**
- Consumes: `LocalAIService` (binds to it), `TimerState`, `OverlayBroadcast`
- Produces: Fully functional IME keyboard with action strip

- [ ] **Step 1: Create `res/xml/method.xml`**

```xml
<input-method xmlns:android="http://schemas.android.com/apk/res/android"
    android:settingsActivity="com.munch.app.ui.settings.SettingsActivity" />
```

- [ ] **Step 2: Declare IME service in `AndroidManifest.xml`**

```xml
<service android:name=".keyboard.MunchIMEService"
         android:label="Munch Keyboard"
         android:permission="android.permission.BIND_INPUT_METHOD"
         android:exported="true">
    <intent-filter>
        <action android:name="android.view.InputMethod" />
    </intent-filter>
    <meta-data android:name="android.view.im"
               android:resource="@xml/method" />
</service>
```

- [ ] **Step 3: Implement `MunchIMEService`**

```kotlin
@AndroidEntryPoint
class MunchIMEService : InputMethodService() {
    override fun onCreateInputView(): View  // returns Compose keyboard view
    private fun handleAnalyze()            // binds LocalAIService, calls runAnalysis()
    private fun handleDraft()              // calls runDraftOnly with recent cached messages
    private fun handleInsertText(text: String)  // currentInputConnection?.commitText(text, 1)
    private fun handleSend()               // commitText("\n") or performEditorAction
}
```

Binds `LocalAIService` on `onBindInput()`, unbinds on `onUnbindInput()`. Registers `BroadcastReceiver` for `OverlayBroadcast.ACTION_INSERT_TEXT`.

On `handleSend()`: if `timerState.isLocked.value` show AlertDialog with copy "Reply now? This may hurt your odds." and [Cancel] [Send Anyway]; if user confirms call `timerState.override()` then send.

- [ ] **Step 4: Implement `KeyboardView` Composable**

```kotlin
@Composable
fun KeyboardView(
    timerState: TimerState,
    onAnalyze: () -> Unit,
    onDraft: () -> Unit,
    onGrade: () -> Unit,
    onKey: (String) -> Unit,
    onBackspace: () -> Unit,
    onSend: () -> Unit
)
```

Action row: 4 buttons. Timer button text: if `timerState.isLocked.value` show `"⏱ {mm:ss formatted remaining}"` else `"⏱ Off"`. Send button: greyed if `timerState.isLocked.value`.

- [ ] **Step 5: Manually test full flow**

Enable Munch keyboard in Android settings → open Tinder (or any messaging app) → tap a text field → Munch keyboard appears → tap Analyze → screenshot permission dialog → overlay appears → tap "USE THIS" on a suggestion → text inserts → tap send → timer starts → send button locks → long-press send → override dialog appears.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/keyboard/ android/app/src/main/res/xml/method.xml
git commit -m "feat(keyboard): Munch IME service — full keyboard with analyze, timer, draft"
```

---

### Task 8: Manual Paste Fallback (Gemini Quota Exceeded)

**Files:**
- Modify: `keyboard/KeyboardView.kt`
- Modify: `keyboard/MunchIMEService.kt`
- Modify: `ai/LocalAIService.kt`

**Interfaces:**
- Consumes: `AnalysisState.Error(type = QUOTA_EXCEEDED)` from `LocalAIService`
- Produces: Inline paste panel in keyboard when Gemini quota is exhausted; calls `AnalysisEngine.analyze()` directly with manually-pasted messages

- [ ] **Step 1: Add `PasteMode` state to `MunchIMEService`** — `val pasteMode: StateFlow<Boolean>`, toggled true when `AnalysisState.Error(QUOTA_EXCEEDED)` received

- [ ] **Step 2: Add paste panel to `KeyboardView`** — shown when `pasteMode == true`: multi-line text field with hint "Paste her messages here (format: Her: ... / You: ...)", [Analyze Text] button, [Cancel] button that exits paste mode

- [ ] **Step 3: Implement `LocalAIService.runAnalysisFromText(rawText: String): Flow<AnalysisState>`** — parse `rawText` into `List<MessageDto>` by splitting on newlines, detecting `Her:` / `You:` prefixes (case-insensitive), skipping unrecognized lines; then run `AnalysisEngine.analyze(messages)`

- [ ] **Step 4: Write test for text parser**

```kotlin
@Test fun `parseManualText extracts sender and content`() {
    val raw = "Her: Hey how are you?\nYou: Good! You?\nHer: Pretty good :)"
    val messages = service.parseManualText(raw)
    assertEquals(3, messages.size)
    assertEquals("woman", messages[0].sender)
    assertEquals("Hey how are you?", messages[0].content)
    assertEquals("user", messages[1].sender)
}
```

- [ ] **Step 5: Run test to verify it passes**

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/keyboard/ android/app/src/main/java/com/munch/app/ai/LocalAIService.kt
git commit -m "feat(keyboard): manual paste fallback when Gemini quota exceeded"
```

---

### Task 9: Reply Scheduler

**Files:**
- Create: `scheduler/ReplyScheduler.kt`
- Create: `scheduler/ScheduledReply.kt`
- Create: `test/scheduler/ReplySchedulerTest.kt`
- Modify: `AndroidManifest.xml` (BroadcastReceiver for AlarmManager)

**Interfaces:**
- Produces: `ReplyScheduler.schedule(reply: ScheduledReply)`, `cancel(id: String)`, `getPending(): List<ScheduledReply>`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `schedule stores reply in Room pending list`() = runTest {
    val reply = ScheduledReply(id = "1", text = "Hey!", triggerAtMs = System.currentTimeMillis() + 60_000)
    scheduler.schedule(reply)
    assertTrue(scheduler.getPending().any { it.id == "1" })
}

@Test fun `cancel removes reply from pending list`() = runTest {
    scheduler.schedule(ScheduledReply("1", "Hey!", System.currentTimeMillis() + 60_000))
    scheduler.cancel("1")
    assertTrue(scheduler.getPending().none { it.id == "1" })
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `ScheduledReply`**

```kotlin
@Parcelize
data class ScheduledReply(
    val id: String,
    val text: String,
    val triggerAtMs: Long,
    val conversationHint: String = ""  // e.g. "Emma on Tinder"
) : Parcelable
```

- [ ] **Step 4: Implement `ReplyScheduler`**

```kotlin
class ReplyScheduler @Inject constructor(
    @ApplicationContext val context: Context,
    private val alarmManager: AlarmManager
) {
    fun schedule(reply: ScheduledReply)  // AlarmManager.setExactAndAllowWhileIdle for < 4hr
    fun cancel(id: String)
    fun getPending(): List<ScheduledReply>  // from local SharedPreferences JSON store
}
```

On alarm fire: `BroadcastReceiver` → show notification: title `"Time to reply to ${conversationHint} 💬"`, actions: [Send Now (deep link to app)], [Snooze 30min], [Edit Reply].

For > 4hr: POST to `https://qstash.upstash.io/v2/publish/{fcm_endpoint}` with `Upstash-Delay` header. Builder note: Upstash API key stored in `KeystoreManager` under `munch_qstash_key` — optional, only needed if user schedules > 4hr replies.

**FCM setup required before this step works:**
1. Create Firebase project at `console.firebase.google.com`
2. Add Android app with package `com.munch.app`
3. Download `google-services.json` → place at `android/app/google-services.json`
4. Add `com.google.gms:google-services` plugin and `firebase-messaging` dependency to `app/build.gradle.kts`
5. Implement `MunchFirebaseMessagingService : FirebaseMessagingService` — `onMessageReceived` shows the scheduled reply notification; declare in `AndroidManifest.xml`
6. Store FCM push token in `KeystoreManager` under `munch_fcm_token` on first run; send to Munch backend via `AccountRepository` if logged in (backend stores it for QStash targeting)

- [ ] **Step 5: Run tests to verify they pass**

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/scheduler/ android/app/src/test/java/com/munch/app/scheduler/
git commit -m "feat(scheduler): AlarmManager reply scheduling with notification actions"
```
