# Munch — Full Architecture Design
**Date:** 2026-12-07  
**Version:** 1.0  
**Status:** Approved

---

## Intent & Why

Munch is a dating AI coach delivered as an Android custom keyboard. The core insight is that advice is useless if the user has to leave their conversation to get it — the keyboard lives inside every messaging and dating app the user already has. The user gets real-time overlaid analysis, drafted replies, a reply cooldown system, and long-term pattern tracking that grades and coaches them over time.

The whole system is BYOK (bring your own key) so inference costs zero for the builder — users configure free-tier API keys from Groq and Gemini via an assisted in-app setup wizard.

**Target user:** Straight men pursuing women on dating apps and messaging platforms.  
**Future:** Gender-configurable version (v2) — onboarding will ask "who are you pursuing?" and adjust all prompts and copy accordingly.

---

## Goals

- Android IME keyboard that works inside any messaging/dating app
- On-screen overlay with analysis, tips, and drafted replies triggered by one tap
- Reply timer with keyboard lockout (configurable, overridable)
- Long-term pattern tracking: what works, what doesn't, overall grade, coaching
- 100% free infrastructure (Cloudflare Workers + D1 + KV)
- BYOK: user provides Groq + Gemini keys; LLM calls never touch the builder's backend
- Assisted key setup wizard built into the app

## Non-Goals

- iOS support (architecture is Android-specific; iOS keyboard restrictions make core features impossible)
- Builder pays for inference (BYOK is a hard constraint)
- Real-time message sync between devices (single-device first)
- Social/sharing features

## Anti-Goals

- A backend that proxies LLM calls (would create inference costs and privacy liability)
- Requiring root or non-standard Android permissions beyond what a typical user will accept
- Replacing the dating app — Munch lives alongside it

## Constraints

- Must work with Android's InputMethodService (IME) framework
- Cloudflare free tier: 100k Worker requests/day, 5GB D1, 100k KV reads/day
- Gemini 2.0 Flash free tier: 1,500 requests/day, 1M tokens/day
- Groq free tier: ~14,400 requests/day on llama-3.3-70b
- No Play Store requirement for launch — distributed as APK sideload

---

## Approaches Considered

### A: Screenshot + Vision AI only *(rejected)*
Pure screenshot capture, no accessibility. Simple permissions but requires manual "analyze" tap every time. No automatic reply timer trigger on send.

### B: Accessibility Service only *(rejected)*
Full screen reading, auto-detection of incoming messages, automatic timer trigger. But requiring Accessibility Service at first launch causes ~40% of users to abandon setup.

### C: Hybrid — Screenshot default, Accessibility opt-in *(chosen)*
Screenshot + Gemini Vision is the default path. Zero scary permissions at install. After first successful analyze session, app offers "enable power mode" to grant Accessibility Service for automatic detection. Best balance of friction and power.

---

## Architecture Overview

```
┌─────────────────────────────────────────────────────┐
│                  Android Device                      │
│                                                      │
│  ┌─────────────┐    ┌──────────────────────────┐   │
│  │  Launcher   │    │   Dating/Messaging App    │   │
│  │    App      │    │   (Tinder, iMessage, etc) │   │
│  │  (Setup,    │    └──────────┬───────────────┘   │
│  │  History,   │               │ user is here       │
│  │  Settings,  │    ┌──────────▼───────────────┐   │
│  │  Grade)     │    │     Munch IME Keyboard    │   │
│  └──────┬──────┘    │  [Analyze][Timer][Draft]  │   │
│         │           └──────────┬───────────────┘   │
│         │                      │                    │
│         │           ┌──────────▼───────────────┐   │
│         │           │    Overlay Service        │   │
│         │           │  (floats above all apps)  │   │
│         │           │  • Interest meter         │   │
│         │           │  • 3 drafted replies      │   │
│         │           │  • Tips panel             │   │
│         │           │  • Reply timer countdown  │   │
│         │           └──────────┬───────────────┘   │
│         │                      │                    │
│         │           ┌──────────▼───────────────┐   │
│         │           │   Local AI Service        │   │
│         └───────────►  • Encrypted key store    │   │
│                     │  • Calls Gemini (vision)  │   │
│                     │  • Calls Groq (text)      │   │
│                     │  • Local pattern cache    │   │
│                     └──────────┬───────────────┘   │
└─────────────────────────────────┴──────────────────-┘
                                  │ HTTPS (user's own keys)
              ┌───────────────────┼──────────────────┐
              │                   │                   │
              ▼                   ▼                   ▼
        Groq API            Gemini API        Cloudflare Workers
        (text gen)          (vision)          (sync + analytics)
        user's key          user's key        builder's infra
```

---

## Component 1: Android IME Keyboard

**Tech:** Kotlin, `InputMethodService`, Jetpack Compose

**Keyboard layout:**
```
┌────────────────────────────────────────────────────┐
│  [🔍 Analyze]  [⏱ 23:14]  [✍ Draft]  [📊 Grade]  │
├────────────────────────────────────────────────────┤
│  q  w  e  r  t  y  u  i  o  p                      │
│   a  s  d  f  g  h  j  k  l                        │
│    z  x  c  v  b  n  m  ⌫                          │
│  [123]  [,]  [         ]  [.]  [→ SEND*]           │
└────────────────────────────────────────────────────┘
  * SEND is locked/greyed during reply timer cooldown
```

**Action buttons:**
- **Analyze** — triggers screenshot capture → Gemini vision → Groq analysis → opens overlay
- **Timer** — shows active countdown; tap to view/adjust; send button greys out during cooldown
- **Draft** — opens overlay in draft mode with 3 AI-suggested replies to tap-to-insert
- **Grade** — shortcut to open Launcher's grade/history screen

**Send button lockout:**
- After user sends a message, cooldown starts automatically (default: AI-recommended wait)
- Send button dims and shows countdown
- Long-press during lockout shows override dialog: *"Reply now? This may hurt your odds."*
- Lockout can be disabled entirely in settings per conversation or globally

---

## Component 2: Overlay Service

**Tech:** Android `WindowManager` with `TYPE_APPLICATION_OVERLAY`, Jetpack Compose

Draws a draggable panel floating above the dating app. Dismissed by swipe or tap-outside.

**Panel layout:**
```
┌─────────────────────────────────────────── ✕ ─┐
│  💬 Analyzing: Tinder · Emma                   │
│  ───────────────────────────────────────────── │
│  Chemistry   ████████░░  78/100  🔥 High        │
│  Interest    ██████░░░░  61/100  📈 Good         │
│  ───────────────────────────────────────────── │
│  💡 She asked two questions — she's            │
│     investing. Don't over-answer. Match        │
│     her energy and add one hook.               │
│  ───────────────────────────────────────────── │
│  SUGGESTED REPLIES                             │
│  ┌───────────────────────────────────────────┐ │
│  │ "Haha fair point — what's the worst one   │ │
│  │  you've tried?"              [USE THIS ✓] │ │
│  ├───────────────────────────────────────────┤ │
│  │ "Bold take. I respect it though 👀"       │ │
│  │                                   [USE]   │ │
│  ├───────────────────────────────────────────┤ │
│  │ "That's actually kind of brilliant"       │ │
│  │                                   [USE]   │ │
│  └───────────────────────────────────────────┘ │
│  ───────────────────────────────────────────── │
│  ⏱ Recommended wait: 25–45 min      [SET]      │
│  📅 Schedule reply for 7:30 PM      [SCHED]    │
└────────────────────────────────────────────────┘
```

**Tapping "USE THIS"** inserts the reply into the keyboard input field.  
**SCHED** saves the draft and fires a notification at the scheduled time.

---

## Component 3: Local AI Service

Runs as a persistent Android `Service`. Holds encrypted API keys via Android Keystore. Makes all LLM calls directly — nothing routes through the Munch backend.

**Analysis pipeline:**
1. Keyboard taps "Analyze" → Service captures screenshot via `MediaProjection`
2. Screenshot → **Gemini 2.0 Flash** (vision) → structured JSON of extracted messages `{sender, content, timestamp}`
3. Extracted messages + local conversation history → **Groq llama-3.3-70b** → analysis JSON `{chemistry_score, interest_level, signals, suggestions[3], recommended_wait_minutes, tip}`
4. Result → Overlay Service to render

**Quota fallback:** If Gemini daily quota is exhausted, app prompts user to paste conversation text manually instead of screenshot.

**Prompts stored locally** (editable in Settings for power users):
- `analysis_system_prompt` — dating coach persona, scoring rubric
- `draft_system_prompt` — reply generation style and tone
- `opener_system_prompt` — cold opener generation

**Local Room DB (offline-first cache):**
- Recent analyses (last 50 sessions)
- Draft history
- Timer history
- Pending scheduled replies

---

## Component 4: Launcher App

Standard Android Activity. Setup wizard, dashboard, settings, and history.

**Screens:**

1. **Onboarding / Setup Wizard** — step-by-step BYOK key configuration
2. **Dashboard** — overall grade, recent sessions, weekly coaching tip
3. **History** — past conversation analyses with outcomes
4. **Patterns** — visual breakdown of what's working and what isn't
5. **Settings** — reply timer defaults, keyboard theme, power mode toggle, key management

**Grade display:**
```
┌────────────────────────────────────┐
│  YOUR MUNCH GRADE                  │
│                                    │
│          B+  74/100                │
│       ████████████░░░░             │
│                                    │
│  ✅ Strong: Opener variety         │
│  ✅ Strong: Reply timing           │
│  ⚠️  Work on: Message length       │
│  ⚠️  Work on: Emoji overuse        │
│                                    │
│  📈 +8 pts this week               │
│  🔥 4-day streak                   │
└────────────────────────────────────┘
```

---

## Component 5: BYOK Setup Wizard

Built into the Launcher. Step-by-step in-app guide with screenshots and deep links.

**Step 1 — Groq (text generation)**
- "Groq is free and powers your reply suggestions — takes 2 minutes"
- Opens groq.com in in-app browser
- Animated walkthrough: sign up → API Keys → Create Key → copy
- Paste field with live validation (makes a test call before proceeding)
- Free tier callout: 14,400 requests/day

**Step 2 — Gemini (screenshot reading)**
- "Gemini reads your conversation screenshots — it's also free"
- Opens aistudio.google.com
- Walkthrough: Get API Key → copy
- Paste + validate
- Free tier callout: 1,500/day vision requests

**Step 3 — Optional: Enable Power Mode**
- Explains Accessibility Service: auto-detects new messages, auto-starts reply timer
- Shows exactly what it can and cannot access (transparency is key to trust)
- "Enable Later" is equally prominent — not required to proceed

**Step 4 — Enable Keyboard**
- Deep link to Android keyboard settings
- Animated guide showing the keyboard toggle

Keys stored in Android Keystore (hardware-backed on supported devices). Never transmitted to Munch backend.

---

## Component 6: Cloudflare Backend

**Purpose:** Optional account sync — grade persistence across reinstalls, session history backup. The app works fully offline without an account.

**Stack:**
- Worker: `munch-api` (new, deploys to existing account)
- D1 database: `munch-db` (new)
- KV namespace: `munch-sessions` (new)

**Worker routes:**
```
POST /api/auth/register        — email + password → JWT
POST /api/auth/login           — email + password → JWT
GET  /api/profile              — user profile + preferences
PUT  /api/profile              — sync preferences

POST /api/sessions             — save completed analysis session summary
GET  /api/sessions             — fetch session history (new device restore)

POST /api/outcomes             — record conversation outcome
GET  /api/analytics/grade      — compute and return current grade
GET  /api/analytics/patterns   — what's working breakdown
GET  /api/coaching/tip         — this week's personalized coaching tip
```

**D1 schema:**
```sql
users (
  id INTEGER PRIMARY KEY,
  email TEXT UNIQUE NOT NULL,
  password_hash TEXT NOT NULL,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
)

sessions (
  id INTEGER PRIMARY KEY,
  user_id INTEGER REFERENCES users(id),
  app_detected TEXT,
  chemistry_score INTEGER,
  interest_level TEXT,
  messages_analyzed INTEGER,
  wait_recommended_minutes INTEGER,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
)

outcomes (
  id INTEGER PRIMARY KEY,
  user_id INTEGER REFERENCES users(id),
  session_id INTEGER REFERENCES sessions(id),
  outcome_type TEXT NOT NULL,
  -- values: 'got_reply','double_text','ghosted','number','date','no_reply'
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
)

patterns (
  id INTEGER PRIMARY KEY,
  user_id INTEGER REFERENCES users(id),
  pattern_key TEXT NOT NULL,
  success_count INTEGER DEFAULT 0,
  fail_count INTEGER DEFAULT 0,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP
  -- pattern_key examples: 'opener_question','long_reply','emoji_heavy','quick_reply'
)
```

**Grade algorithm (server-side):**
- Base: 50
- +/- weighted by outcome rates per pattern
- Recent sessions (last 30 days) count 2×
- Letter bands: A(90+), B(75–89), C(60–74), D(45–59), F(<45)

**KV (munch-sessions):** JWT session tokens, TTL 7 days.

---

## Component 7: Reply Scheduling

**Local (< 4 hours):** Android `AlarmManager` with exact alarm permission. Fires a notification with the drafted reply as a quick-reply action.

**Extended (> 4 hours):** Upstash QStash (free: 500 messages/day) — Worker enqueues the delayed message, FCM fires a push notification at scheduled time.

**Notification format:**
> "Time to reply to Emma 💬"  
> [Send Now] [Snooze 30min] [Edit Reply]

---

## Pattern Tracking Detail

Each analysis session extracts signals that feed pattern tracking:

| Pattern Key | Values |
|---|---|
| `opener_type` | question / observation / compliment / statement |
| `reply_speed` | instant (<5min) / fast (5–30min) / normal (30min–3hr) / slow (3hr+) |
| `message_length` | short (<20w) / medium (20–60w) / long (>60w) |
| `emoji_density` | none / light / heavy |
| `question_count` | 0 / 1 / 2+ questions per message |
| `double_text` | boolean — did user reply before she responded |

**Outcome recording:** After each session, Launcher shows "How'd it go?" with one-tap outcomes. Voluntary but gamified (streak tracking, grade improvement pushes).

---

## BYOK Provider Summary

| Provider | Purpose | Free Tier | Setup Time |
|---|---|---|---|
| Groq | Text generation, advice, drafts | 14,400 req/day | ~2 min |
| Gemini 2.0 Flash | Vision / screenshot reading | 1,500 req/day | ~2 min |
| FCM (Google) | Push notifications for scheduled replies | Free (unlimited) | Included with Gemini |

---

## APK Distribution

**Phase 1:** Direct APK download from a Cloudflare Pages hosted landing page (free). User enables "Install from unknown sources."

**Phase 2:** Google Play Store ($25 one-time fee) for broader reach and auto-updates.

**Build:** Kotlin + Gradle + Android Studio. CI via GitHub Actions (free tier). APK signed with release keystore.

---

## Builder Calls (made without explicit client input)

| Decision | Call | Reason |
|---|---|---|
| Android min SDK | API 26 (Android 8.0) | Covers 97%+ of active Android devices |
| Keyboard theme | Dark by default | Matches most dating app UIs |
| Default reply timer | 30 minutes | Conservative safe default; AI overrides per session |
| Overlay position | Bottom-anchored, draggable | Least intrusive starting position |
| Local DB | Room (SQLite wrapper) | Standard Android, no extra setup |
| Backend auth | Email + password JWT, no OAuth | Keeps setup simple for sideloaded APK |
| Backend account | Optional | App works fully offline; account enables sync |

---

## What's Left to the Builder

- Keyboard visual theme and color system
- System prompt copy for the dating coach persona (tone, scoring rubric)
- Gemini message extraction JSON schema definition
- Edge cases: group chats, voice messages, image-only messages
- Play Store listing copy and screenshots
- Privacy policy (required for Play Store + Accessibility Service disclosure)
- Future: gender-configurable prompt/copy system (v2)
