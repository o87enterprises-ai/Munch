---
title: Munch GPT
emoji: 🧲
colorFrom: pink
colorTo: red
sdk: docker
app_port: 8000
pinned: false
---

# Munch — AI Dating Keyboard

An Android custom keyboard that lives inside your dating and messaging apps, giving you real-time coaching, drafted replies, and a reply timer — without ever leaving your conversation.

## How It Works

1. Install the Munch keyboard APK
2. Run the setup wizard — connect your free Groq and Gemini API keys (takes ~4 minutes)
3. Open any dating or messaging app
4. Tap **Analyze** on the keyboard → Munch reads the conversation and shows a floating panel with:
   - Chemistry score + interest level
   - 3 AI-drafted replies to tap-insert
   - Recommended wait time + reply timer lockout
   - Coaching tip specific to this conversation
5. Over time Munch tracks what works, grades your texting, and coaches you to improve

## Features

- **On-screen overlay** — advice floats above your app, nothing to switch between
- **Reply timer** — keyboard locks the send button during your cooldown; long-press to override
- **Draft + schedule** — save a reply and get notified when it's time to send
- **Pattern tracking** — Munch learns what opener styles, reply speeds, and message lengths work for you
- **Overall grade** — A–F score with strengths and improvement areas
- **Weekly coaching tip** — based on your actual patterns, not generic advice
- **BYOK (Bring Your Own Key)** — your free Groq + Gemini keys power everything; zero inference cost

## Free API Keys Setup

Munch uses your own free API keys — no subscription required for core features:

| Provider | Purpose | Free Tier | Link |
|---|---|---|---|
| Groq | Reply drafting + analysis | 14,400 req/day | groq.com |
| Google Gemini | Screenshot reading (vision) | 1,500 req/day | aistudio.google.com |

The in-app setup wizard walks you through getting both keys in about 4 minutes.

## Architecture

```
Android Keyboard (IME)
  → Screenshot → Gemini (your key) → extract messages
  → Messages → Groq (your key) → analysis + replies
  → Results → floating overlay panel

Cloudflare Workers + D1 (optional sync)
  → Account → grade history → cross-device restore
```

All LLM calls go directly from your device to Groq/Gemini using your keys. The Munch backend only stores anonymized session summaries for grade tracking — it never sees your messages.

## Project Structure

```
workers/munch-api/          — Cloudflare Worker API (auth, sessions, analytics)
  src/
    index.ts                — Hono router + CORS
    auth.ts                 — JWT register/login/refresh
    sessions.ts             — session sync
    outcomes.ts             — outcome recording
    analytics.ts            — grade algorithm + patterns + coaching tip
    profile.ts              — user preferences
    db.ts                   — D1 typed query helpers
  schema.sql                — D1 database schema
  wrangler.toml

android/                    — Android app + keyboard (Kotlin + Jetpack Compose)
  app/src/main/java/com/munch/app/
    keyboard/               — IME service + keyboard UI + timer
    overlay/                — WindowManager floating panel
    ai/                     — LLM pipeline (Gemini extract → Groq analyze)
    scheduler/              — AlarmManager + QStash reply scheduling
    analytics/              — pattern tracking + grade calculator + coaching
    ui/                     — onboarding wizard, dashboard, history, settings
    data/                   — Room DB, Retrofit clients, repositories, Keystore

landing/                    — Cloudflare Pages APK download site

docs/superpowers/
  specs/                    — architecture design doc
  plans/                    — 4-part implementation plan
```

## Implementation Plans

Build in this order:

| Plan | Builds | File |
|---|---|---|
| Plan 1 | Cloudflare backend | `docs/superpowers/plans/2026-12-07-munch-plan-1-cloudflare-backend.md` |
| Plan 2 | Android core + BYOK wizard | `docs/superpowers/plans/2026-12-07-munch-plan-2-android-core.md` |
| Plan 3 | Keyboard + overlay + AI pipeline | `docs/superpowers/plans/2026-12-07-munch-plan-3-keyboard-overlay.md` |
| Plan 4 | Pattern tracking + grade + coaching | `docs/superpowers/plans/2026-12-07-munch-plan-4-patterns-grade.md` |

## Deployment

**Backend:** `wrangler deploy` from `workers/munch-api/`

**Android:** `./gradlew assembleRelease` from `android/` → sign APK → upload to Cloudflare R2 → link from landing page

**Landing page:** `wrangler pages deploy landing/`

## Documentation

- `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md` — full architecture
- `QUICKSTART.md` — developer quickstart
- `HANDOFF.md` — phase 2 roadmap (profit model + marketing)
