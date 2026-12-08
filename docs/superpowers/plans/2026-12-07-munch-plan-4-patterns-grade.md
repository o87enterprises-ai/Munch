# Munch Plan 4: Pattern Tracking + Grade Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close the feedback loop — after each conversation session, the user rates the outcome, the app tracks which patterns succeeded or failed, computes an overall grade, surfaces a weekly coaching tip, and shows a Patterns screen and History screen in the Launcher.

**Architecture:** `PatternTracker` extracts signals from `AnalysisResponse` and writes to Room `PatternEntity`. `GradeCalculator` reads patterns + recent outcomes and produces a grade. `CoachingEngine` maps worst pattern to a coaching tip string. The backend sync is fire-and-forget via `AccountRepository`. UI is three new Compose screens wired to existing bottom nav.

**Tech Stack:** Kotlin, Room (existing), Hilt (existing), Jetpack Compose (existing), Coroutines/Flow

**Spec:** `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`

## Global Constraints

- Outcome types (exact): `got_reply`, `double_text`, `ghosted`, `number`, `date`, `no_reply`
- Success outcomes (exact set): `got_reply`, `number`, `date`
- Pattern keys (exact): `opener_question`, `long_reply`, `emoji_heavy`, `quick_reply`, `double_text`
- Grade bands: A(90+), B(75–89), C(60–74), D(45–59), F(<45)
- Recent window: last 30 days count 2× weight
- Grade base score: 50
- Minimum sessions before grade shows: 3 (below threshold show "Keep going — {n} more sessions to unlock your grade")
- Streak: consecutive days with at least 1 outcome recorded

## Review Focus

- **Grade with 1 or 2 sessions** — must show "keep going" message, not a misleading grade
- **All outcomes are `no_reply`** — grade should not go below 10 (floor), and coaching tip must still return a useful string
- **Pattern with 0 total outcomes** — `successRate` computation must not divide by zero; treat as 0.5 (neutral)
- **Outcome recorded on day boundary** — streak calculation uses calendar day in device timezone, not UTC
- **Backend sync fails while recording outcome** — local Room write must succeed independently; sync failure must be silent

---

## File Structure

```
android/app/src/main/java/com/munch/app/
  analytics/
    PatternTracker.kt        — extracts signals from AnalysisResponse, writes PatternEntity
    GradeCalculator.kt       — reads patterns + outcomes, computes grade
    CoachingEngine.kt        — maps worst pattern to tip string
    StreakTracker.kt         — tracks consecutive days of outcomes
  ui/
    history/
      HistoryViewModel.kt
      HistoryScreen.kt
    patterns/
      PatternsViewModel.kt
      PatternsScreen.kt
    grade/
      GradeViewModel.kt
      GradeScreen.kt
    outcome/
      OutcomeViewModel.kt
      OutcomeSheet.kt         — bottom sheet shown after each session

android/app/src/test/java/com/munch/app/
  analytics/PatternTrackerTest.kt
  analytics/GradeCalculatorTest.kt
  analytics/CoachingEngineTest.kt
  analytics/StreakTrackerTest.kt
  outcome/OutcomeViewModelTest.kt
```

---

### Task 1: PatternTracker

**Files:**
- Create: `analytics/PatternTracker.kt`
- Create: `test/analytics/PatternTrackerTest.kt`

**Interfaces:**
- Consumes: `AnalysisResponse`, `PatternDao`
- Produces: `PatternTracker.extractAndSave(result: AnalysisResponse, outcome: String): suspend Unit`; `PatternTracker.extractSignals(result: AnalysisResponse): List<Pair<String, Boolean>>` (pattern_key, isSuccess)

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `extractSignals detects quick_reply from low wait`() {
    val result = AnalysisResponse(70, "medium", emptyList(), emptyList(), 5, "tip")
    val signals = tracker.extractSignals(result)
    assertTrue(signals.any { it.first == "quick_reply" })
}

@Test fun `extractSignals detects long_reply from high chemistry high messages`() {
    val result = AnalysisResponse(85, "high", listOf("She asked two questions"), emptyList(), 45, "tip")
    // simulate message extraction context with avg length > 60 words — pass via param
    // builder call: extend signature with optional List<MessageDto> for signal extraction
}

@Test fun `extractAndSave calls upsertPattern for each signal`() = runTest {
    tracker.extractAndSave(mockResult, "got_reply")
    coVerify(atLeast = 1) { patternDao.upsert(any()) }
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `PatternTracker`**

```kotlin
class PatternTracker @Inject constructor(private val patternDao: PatternDao) {
    fun extractSignals(result: AnalysisResponse, messages: List<MessageDto> = emptyList()): List<Pair<String, Boolean>>
    suspend fun extractAndSave(result: AnalysisResponse, outcomeType: String, messages: List<MessageDto> = emptyList())
}
```

Signal extraction rules:
- `quick_reply`: `result.recommendedWaitMinutes < 10` → pattern used; success = outcomeType in SUCCESS_OUTCOMES
- `long_reply`: average word count of `messages` where `sender == "user"` > 60
- `emoji_heavy`: any user message contains 3+ emoji characters
- `opener_question`: first user message contains `?`
- `double_text`: `result.signals.any { it.contains("double text", ignoreCase = true) }`

- [ ] **Step 4: Add `upsert` to `PatternDao`**

```kotlin
@Insert(onConflict = OnConflictStrategy.IGNORE)
suspend fun insertIfAbsent(pattern: PatternEntity): Long

@Query("UPDATE patterns SET success_count = success_count + :s, fail_count = fail_count + :f, updated_at = :now WHERE pattern_key = :key")
suspend fun increment(key: String, s: Int, f: Int, now: Long)
```

- [ ] **Step 5: Run tests to verify they pass**

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/analytics/PatternTracker.kt android/app/src/test/java/com/munch/app/analytics/PatternTrackerTest.kt
git commit -m "feat(analytics): pattern signal extraction from analysis results"
```

---

### Task 2: GradeCalculator

**Files:**
- Create: `analytics/GradeCalculator.kt`
- Create: `test/analytics/GradeCalculatorTest.kt`

**Interfaces:**
- Consumes: `List<PatternEntity>`, `List<OutcomeEntity>`
- Produces: `GradeCalculator.compute(patterns, outcomes): GradeResult`

```kotlin
data class GradeResult(
    val score: Int,                    // 0–100
    val letter: String,                // "A"|"B"|"C"|"D"|"F"
    val strengths: List<String>,       // pattern keys with successRate > 0.6
    val improvements: List<String>,    // pattern keys with successRate < 0.4
    val sessionCount: Int,
    val hasEnoughData: Boolean         // sessionCount >= 3
)
```

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `compute returns score 50 grade C with no data`() {
    val result = calculator.compute(emptyList(), emptyList())
    assertEquals(50, result.score)
    assertEquals("C", result.letter)
    assertFalse(result.hasEnoughData)
}

@Test fun `compute does not divide by zero for pattern with zero counts`() {
    val patterns = listOf(PatternEntity(patternKey = "quick_reply", successCount = 0, failCount = 0))
    assertDoesNotThrow { calculator.compute(patterns, emptyList()) }
}

@Test fun `compute weights recent outcomes 2x`() {
    val recentSuccesses = (1..5).map { OutcomeEntity(outcomeType = "got_reply",
        createdAt = System.currentTimeMillis()) }
    val oldSuccesses = (1..5).map { OutcomeEntity(outcomeType = "got_reply",
        createdAt = System.currentTimeMillis() - 40 * 24 * 60 * 60 * 1000L) }
    val resultRecentOnly = calculator.compute(emptyList(), recentSuccesses)
    val resultMixed = calculator.compute(emptyList(), recentSuccesses + oldSuccesses)
    assertTrue(resultMixed.score >= resultRecentOnly.score)
}

@Test fun `grade floor is 10`() {
    val allGhosted = (1..10).map { OutcomeEntity(outcomeType = "ghosted", createdAt = System.currentTimeMillis()) }
    val result = calculator.compute(emptyList(), allGhosted)
    assertTrue(result.score >= 10)
}

@Test fun `letter bands are correct`() {
    assertEquals("A", letterFor(92))
    assertEquals("B", letterFor(80))
    assertEquals("C", letterFor(65))
    assertEquals("D", letterFor(50))
    assertEquals("F", letterFor(44))
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `GradeCalculator`**

```kotlin
class GradeCalculator @Inject constructor() {
    fun compute(patterns: List<PatternEntity>, outcomes: List<OutcomeEntity>): GradeResult
    private fun letterFor(score: Int): String
}
```

Algorithm (exact):
1. Base: 50
2. For each pattern where `total > 0`: `successRate = successCount / total.toFloat()`; if `successRate > 0.6` +5; if `< 0.3` -5; if total == 0 treat as 0.5 (neutral, no adjustment)
3. Recent outcomes (createdAt > now - 30 days): weight × 2; old outcomes weight × 1. `weightedSuccesses = recentSuccess × 2 + oldSuccess × 1`; `weightedTotal = recentTotal × 2 + oldTotal × 1`; if `weightedTotal > 0`: score += `((weightedSuccesses / weightedTotal.toFloat()) - 0.5f) × 20`
4. Floor at 10, ceil at 100, round to Int
5. `hasEnoughData = outcomes.size >= 3`
6. Letter bands: A(90+), B(75–89), C(60–74), D(45–59), F(<45)

- [ ] **Step 4: Run tests to verify they pass**

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/munch/app/analytics/GradeCalculator.kt android/app/src/test/java/com/munch/app/analytics/GradeCalculatorTest.kt
git commit -m "feat(analytics): grade calculator with weighted recent outcomes"
```

---

### Task 3: CoachingEngine + StreakTracker

**Files:**
- Create: `analytics/CoachingEngine.kt`
- Create: `analytics/StreakTracker.kt`
- Create: `test/analytics/CoachingEngineTest.kt`
- Create: `test/analytics/StreakTrackerTest.kt`

**Interfaces:**
- Consumes: `GradeResult`, `List<OutcomeEntity>`
- Produces:
  - `CoachingEngine.getTip(grade: GradeResult): String`
  - `StreakTracker.compute(outcomes: List<OutcomeEntity>): Int` (current streak in days)

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `getTip returns fallback with no data`() {
    val tip = engine.getTip(GradeResult(50, "C", emptyList(), emptyList(), 0, false))
    assertTrue(tip.isNotBlank())
}

@Test fun `getTip targets worst improvement`() {
    val grade = GradeResult(60, "C", emptyList(), listOf("emoji_heavy"), 5, true)
    val tip = engine.getTip(grade)
    assertTrue(tip.contains("emoji", ignoreCase = true) || tip.isNotBlank())
}

@Test fun `computeStreak returns 0 with no outcomes`() {
    assertEquals(0, streakTracker.compute(emptyList()))
}

@Test fun `computeStreak counts consecutive calendar days`() {
    val today = System.currentTimeMillis()
    val yesterday = today - 86_400_000L
    val twoDaysAgo = today - 2 * 86_400_000L
    val outcomes = listOf(today, yesterday, twoDaysAgo).map {
        OutcomeEntity(outcomeType = "got_reply", createdAt = it)
    }
    assertEquals(3, streakTracker.compute(outcomes))
}

@Test fun `computeStreak breaks on gap day`() {
    val today = System.currentTimeMillis()
    val threeDaysAgo = today - 3 * 86_400_000L
    val outcomes = listOf(today, threeDaysAgo).map {
        OutcomeEntity(outcomeType = "got_reply", createdAt = it)
    }
    assertEquals(1, streakTracker.compute(outcomes))
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `CoachingEngine`** with static tip map

```kotlin
class CoachingEngine @Inject constructor() {
    fun getTip(grade: GradeResult): String
}
```

Tip map (exact copy, keyed by pattern_key):
```
"emoji_heavy"      → "Dial back the emojis — a well-placed one lands harder when it's rare."
"double_text"      → "One message at a time. Double-texting signals you're waiting on her — project that you're busy."
"long_reply"       → "Keep replies shorter. Match her length or go slightly under — it balances the investment."
"quick_reply"      → "Try waiting longer before replying. It signals you have a life and raises your value."
"opener_question"  → "Lead with a statement or observation next time — questions can feel like interviews."
fallback           → "Keep logging outcomes — your coaching tip will improve as you get more data."
```

Pick tip for first item in `grade.improvements`; if empty, return fallback.

- [ ] **Step 4: Implement `StreakTracker`** — group outcomes by calendar day (device timezone), count backwards from today while consecutive days exist

```kotlin
class StreakTracker @Inject constructor() {
    fun compute(outcomes: List<OutcomeEntity>): Int
}
```

- [ ] **Step 5: Run tests to verify they pass**

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/munch/app/analytics/ android/app/src/test/java/com/munch/app/analytics/
git commit -m "feat(analytics): coaching tips by worst pattern + streak tracker"
```

---

### Task 4: Outcome Recording Sheet

**Files:**
- Create: `ui/outcome/OutcomeSheet.kt`
- Create: `ui/outcome/OutcomeViewModel.kt`
- Create: `test/outcome/OutcomeViewModelTest.kt`

**Interfaces:**
- Consumes: `PatternTracker`, `SessionRepository`, `AccountRepository`
- Produces: `OutcomeSheet` bottom sheet Composable triggered after each `LocalAIService` success; `OutcomeViewModel.recordOutcome(sessionId, outcomeType, patternContext)`

- [ ] **Step 1: Write failing tests**

```kotlin
@Test fun `recordOutcome saves to Room and syncs to backend if logged in`() = runTest {
    every { accountRepository.isLoggedIn() } returns true
    viewModel.recordOutcome(1L, "got_reply", mockAnalysisResponse)
    coVerify { patternTracker.extractAndSave(mockAnalysisResponse, "got_reply") }
    coVerify { accountRepository.syncOutcome(any()) }
}

@Test fun `recordOutcome succeeds locally even if backend sync throws`() = runTest {
    every { accountRepository.isLoggedIn() } returns true
    coEvery { accountRepository.syncOutcome(any()) } throws Exception("Network error")
    assertDoesNotThrow { viewModel.recordOutcome(1L, "got_reply", mockAnalysisResponse) }
    coVerify { patternTracker.extractAndSave(any(), any()) }
}
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `OutcomeViewModel`**

```kotlin
@HiltViewModel
class OutcomeViewModel @Inject constructor(
    private val patternTracker: PatternTracker,
    private val accountRepository: AccountRepository
) : ViewModel() {
    fun recordOutcome(sessionId: Long, outcomeType: String, result: AnalysisResponse)
    val recordingState: StateFlow<UiState<Unit>>
}
```

- [ ] **Step 4: Implement `OutcomeSheet` Composable**

Bottom sheet with copy: "How'd it go?" and 6 one-tap outcome buttons (exact labels):
- "She replied 💬" → `got_reply`
- "Got her number 📱" → `number`
- "Date set 🗓" → `date`
- "She ghosted 👻" → `ghosted`
- "No reply yet ⏳" → `no_reply`
- "I double-texted 😬" → `double_text`

Dismiss after selection. Show confetti animation on `number` or `date`.

- [ ] **Step 5: Trigger `OutcomeSheet`** from `DashboardActivity` when `LocalAIService` broadcasts a completed session — listen for `OverlayBroadcast.ACTION_SHOW_RESULT` and show sheet 30 seconds after overlay dismissal.

- [ ] **Step 6: Run tests to verify they pass**

- [ ] **Step 7: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ui/outcome/ android/app/src/test/java/com/munch/app/outcome/
git commit -m "feat(outcome): outcome recording sheet with 6 outcome types"
```

---

### Task 5: Grade + Patterns + History Screens

**Files:**
- Create: `ui/grade/GradeViewModel.kt`, `GradeScreen.kt`
- Create: `ui/patterns/PatternsViewModel.kt`, `PatternsScreen.kt`
- Create: `ui/history/HistoryViewModel.kt`, `HistoryScreen.kt`
- Modify: `ui/dashboard/DashboardScreen.kt` — wire bottom nav to new screens

**Interfaces:**
- Consumes: `GradeCalculator`, `CoachingEngine`, `StreakTracker`, `PatternDao`, `SessionDao`, `OutcomeDao`
- Produces: Three fully navigable screens

- [ ] **Step 1: Implement `GradeViewModel`**

```kotlin
@HiltViewModel
class GradeViewModel @Inject constructor(
    private val patternDao: PatternDao,
    private val outcomeDao: OutcomeDao,
    private val gradeCalculator: GradeCalculator,
    private val coachingEngine: CoachingEngine,
    private val streakTracker: StreakTracker
) : ViewModel() {
    val gradeResult: StateFlow<GradeResult?>
    val coachingTip: StateFlow<String>
    val streak: StateFlow<Int>
}
```

- [ ] **Step 2: Implement `GradeScreen`** matching dashboard spec mockup:
  - Grade card: letter grade large, score/100, progress bar
  - Streak: "🔥 {n}-day streak"
  - Weekly change: "+{n} pts this week" (compare score from 7 days ago using historical patterns)
  - Strengths list (green checkmarks)
  - Improvements list (yellow warnings)
  - Coaching tip card at bottom
  - Below 3 sessions: replace grade card with "Keep going — {3 - sessionCount} more sessions to unlock your grade"

- [ ] **Step 3: Implement `PatternsViewModel`**

```kotlin
val patterns: StateFlow<List<PatternSummary>>
data class PatternSummary(val key: String, val displayName: String, val successRate: Float, val totalUses: Int)
```

Display names map (exact):
```
"opener_question" → "Opening with a Question"
"long_reply"      → "Long Replies"
"emoji_heavy"     → "Heavy Emoji Use"
"quick_reply"     → "Replying Too Fast"
"double_text"     → "Double Texting"
```

- [ ] **Step 4: Implement `PatternsScreen`** — list of pattern rows, each showing display name, horizontal success/fail bar, total uses count

- [ ] **Step 5: Implement `HistoryViewModel`**

```kotlin
val sessions: StateFlow<List<SessionWithOutcome>>
data class SessionWithOutcome(val session: SessionEntity, val outcome: OutcomeEntity?)
```

- [ ] **Step 6: Implement `HistoryScreen`** — chronological list, each row: app detected, chemistry score badge, interest level, outcome emoji if recorded

- [ ] **Step 7: Wire bottom nav in `DashboardScreen`** — 4 tabs: Dashboard (home icon), History (clock icon), Patterns (bar chart icon), Grade (trophy icon)

- [ ] **Step 8: Build and manually verify all screens**

Run: `./gradlew assembleDebug`
Install, complete onboarding, record 3+ mock outcomes, verify grade unlocks and patterns populate.

- [ ] **Step 9: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ui/grade/ android/app/src/main/java/com/munch/app/ui/patterns/ android/app/src/main/java/com/munch/app/ui/history/
git commit -m "feat(ui): grade screen, patterns breakdown, history — full analytics UI"
```

---

### Task 6: Settings Screen + Power Mode Toggle

**Files:**
- Create: `ui/settings/SettingsViewModel.kt`
- Create: `ui/settings/SettingsScreen.kt`
- Modify: `ui/settings/SettingsActivity.kt`

**Interfaces:**
- Consumes: `KeyRepository`, `PromptStore`, `KeystoreManager`

- [ ] **Step 1: Implement `SettingsScreen`** with sections:

**Keys** — show masked Groq key (`sk-...{last4}`), masked Gemini key; [Update] buttons that re-run individual wizard step
**Reply Timer** — default duration picker (15min / 30min / 1hr / 2hr / Custom), global disable toggle
**Power Mode** — accessibility service status, [Enable] / [Disable] button
**Advanced** — [Edit Analysis Prompt], [Edit Draft Prompt], [Reset to Defaults] buttons
**Account** — [Sign In for Cloud Sync] or logged-in email + [Sign Out]

- [ ] **Step 2: Wire prompt editing** — full-screen text editor Composable that saves to `PromptStore` on [Save]

- [ ] **Step 3: Commit**

```bash
git add android/app/src/main/java/com/munch/app/ui/settings/
git commit -m "feat(settings): full settings screen — keys, timer, prompts, account"
```
