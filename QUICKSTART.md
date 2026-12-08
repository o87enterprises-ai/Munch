# Munch — Developer Quickstart

## What This Is

Munch is an Android custom keyboard + Cloudflare Workers backend. The keyboard lives inside dating and messaging apps, giving real-time AI coaching via a floating overlay. All LLM inference is BYOK (user's own free Groq + Gemini keys).

---

## Prerequisites

- Node.js 18+ and npm
- Wrangler v3 (`npm install -g wrangler`)
- Android Studio (Hedgehog or later)
- A Cloudflare account (free tier)
- A Groq API key (free at groq.com)
- A Google AI Studio API key (free at aistudio.google.com)

---

## 1. Backend Setup (Cloudflare Worker)

```bash
cd workers/munch-api
npm install

# Create D1 database
wrangler d1 create munch-db
# Copy the returned database_id into wrangler.toml

# Create KV namespace
wrangler kv namespace create munch-sessions
# Copy the returned id into wrangler.toml

# Apply schema
wrangler d1 execute munch-db --local --file=schema.sql  # local dev
wrangler d1 execute munch-db --file=schema.sql           # production

# Set JWT secret
wrangler secret put JWT_SECRET

# Run locally
wrangler dev

# Deploy
wrangler deploy
```

**Test it:**
```bash
curl -X POST https://munch-api.<account>.workers.dev/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"test@munch.dev","password":"testpass123"}'
# Expected: { "success": true, "access_token": "...", "refresh_token": "..." }
```

---

## 2. Android Setup

```bash
cd android

# Copy your backend URL to local.properties
echo 'BACKEND_BASE_URL=https://munch-api.<account>.workers.dev' >> local.properties

# Build debug APK
./gradlew assembleDebug

# Install on connected device/emulator
adb install app/build/outputs/apk/debug/app-debug.apk
```

**Run tests:**
```bash
./gradlew test          # unit tests
./gradlew connectedTest # instrumented tests (device required)
```

---

## 3. First Run Flow

1. App launches → **Onboarding Wizard**
2. Step 1: Paste Groq API key → validated live
3. Step 2: Paste Gemini API key → validated live
4. Step 3: Enable Power Mode (optional — Accessibility Service)
5. Step 4: Enable Munch keyboard in Android Settings
6. Done → **Dashboard**

Open any messaging app, tap a text field, switch to Munch keyboard, tap **🔍 Analyze**.

---

## 4. Key Configuration

| Setting | Where |
|---|---|
| Backend URL | `android/local.properties` → `BACKEND_BASE_URL` |
| JWT secret | Cloudflare secret → `wrangler secret put JWT_SECRET` |
| Groq key | User-provided in app onboarding |
| Gemini key | User-provided in app onboarding |

---

## 5. Project Structure

```
workers/munch-api/      Cloudflare Worker backend
android/                Android app + keyboard
landing/                Cloudflare Pages APK download site
docs/superpowers/
  specs/                Architecture design doc
  plans/                4-part implementation plan (Plan 1–4)
```

---

## 6. Implementation Plans

The full build is broken into 4 sequential plans — each produces working, testable software:

| Plan | File |
|---|---|
| 1 — Cloudflare backend | `docs/superpowers/plans/2026-12-07-munch-plan-1-cloudflare-backend.md` |
| 2 — Android core + BYOK wizard | `docs/superpowers/plans/2026-12-07-munch-plan-2-android-core.md` |
| 3 — Keyboard + overlay + AI pipeline | `docs/superpowers/plans/2026-12-07-munch-plan-3-keyboard-overlay.md` |
| 4 — Pattern tracking + grade + coaching | `docs/superpowers/plans/2026-12-07-munch-plan-4-patterns-grade.md` |

---

## 7. Troubleshooting

**Worker 401 on all routes** — JWT_SECRET not set. Run `wrangler secret put JWT_SECRET`.

**Analyze does nothing** — Screenshot permission not granted. Tap Analyze, accept the MediaProjection permission dialog.

**Overlay doesn't appear** — `SYSTEM_ALERT_WINDOW` not granted. App will redirect to Settings → Display over other apps.

**Gemini quota exceeded** — Tap Analyze → paste mode appears in keyboard. Paste conversation manually using `Her: ... / You: ...` format.

**Grade shows "Keep going"** — Need 3+ recorded outcomes. After each analyze session, use the "How'd it go?" sheet to log an outcome.
