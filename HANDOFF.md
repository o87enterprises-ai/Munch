# Munch — Phase 2 Handoff: Profit Model & Marketing Strategy

**Date:** 2026-12-08  
**Status:** Tiers revised, spec and plans updated, **Android build started** in `android/` (clipboard version). Debug APK builds; core tests pass. Not yet tested on a device or with a real Groq key.

---

## Where We Are

The keyboard product lives in `android/` (`core` = rules and Groq client, `app` = keyboard and setup screen). The rest of the repo is the old FastAPI web app.

Build: `cd android; .\gradlew.bat :core:test :app:assembleDebug`  
APK: `android/app/build/outputs/apk/debug/app-debug.apk`

**Works in code:** keyboard, clipboard Analyze, tier limits and history, Pro suggestion, Premium+ lockout, exit advice, bad boy openers, outcomes and score, Unlimited tone profile.

Reply wait = her reply time + 10%. Original logo and colors are in the app. A confirmed date unlocks Date Night Dash (original game; the earlier Pac-Man-style one was not found in this repo).

**Before publishing:** `web_interface/logo.png` shows a character very close to Ms. Pac-Man (Bandai Namco). It risks a Play takedown or legal claim; get an original mascot.

**Still to do:** full device test, testing screen reading (opt-in accessibility service, built) in each app, Play accessibility declaration, history screen, pattern breakdown, guided key wizard, billing (release builds are Free until then), landing page, app icon.

Text model is Groq `openai/gpt-oss-120b`; the old `llama-3.3-70b-versatile` was shut down 2026-08-16.

---

## Phase 2: Profit Model

Generous free tier, very low paid entry point. BYOK on every tier, so inference costs the builder nothing.

| | Free | Pro | Premium | Unlimited |
|---|---|---|---|---|
| Price (assumed monthly) | $0 | $0.99 | $9.99 | $19.99 |
| Analyzes per day | 3 | 10 | Unlimited | Unlimited |
| History | None | 3 days | 7 days | Unlimited |
| Account-wide score + guidance | No | No | Yes | Yes |
| Reply lockout | None | Suggestion only | Full timer with bypass | Full timer with bypass |
| Exit advice (when to walk away) | No | No | Yes | Yes |
| Reads the whole thread (auto-scroll) | No | No | Yes | Yes |
| Ask the coach follow-ups, per thread | No | No | 3 | Unlimited |
| Bad boy openers | No | No | Yes | Yes |
| Per-conversation tone building | No | No | No | Yes |

**Keyboard features, all tiers:** sticky shift (one letter) with caps lock on a double tap, swipe typing, word suggestions (completions and next word, learned on the device, off in password/email/URL fields), voice to text (system speech screen, no mic permission), and 10 masculine emojis (💪 😎 😏 🔥 👊 🤙 🏋️ 🍺 🦁 🏆).

**Typing feel (Gboard-style):** the key area is one custom view (`KeyboardView.kt`) that reads its own touches, so there are no dead gaps between keys and fast typing rolls over. Haptic tap and key-pop preview. Press and hold for accents, digits (top row) and punctuation (`,` and `.` reach `'`). Auto-capitalisation at sentence starts and as the field requests. Double space gives a full stop; punctuation closes up a space a swipe or suggestion added. `dont` becomes `don't` and `i` becomes `I`, and one backspace puts back exactly what was typed. Backspace repeats faster, then by word; after a swipe it removes the whole word. Slide across the space bar to move the cursor. The Enter key shows the field's action (send, search, go, done). The rules live in `core/.../TypingRules.kt` and are unit tested; the touch view needs a check on a real phone.

**Typing feel settings** (Munch app, "Typing feel", stored in `Store`): number row on/off (digit row above the letters; with it off the top letters carry a digit hint and long-press), key vibration (off/light/medium/strong), key sound (off/quiet/normal/loud), swipe trail on/off. The buzz and click use Munch's own settings (`KeyFeedback.kt`, `VIBRATE` permission, a generated click played by a SoundPool), so they do not depend on the phone's touch-vibration or touch-sound switches. A swipe that matches no word gives a double buzz instead of silence; a slide too short to be a word is typed as a tap on the key it started on. The suggestion bar is always three fixed slots (`Words.suggest`): completions mid-word, likely next words between words, defaults otherwise; hidden only in password, email and URL fields. After a swipe the line, the keys it crossed, the letters read and the chosen word stay on screen for about a second.

**Tones, Pro and up (not Free):** Mysterious, Bad Boy, Pretty Boy, Comedian, Playful, Hard to Get ("Mr. Get Money"). Picked with the 🎭 button on the keyboard; shapes the drafted replies and openers. Separate from Unlimited's per-conversation tone profile.

- **Free:** every analyze is a fresh agent with zero history. No conversation data saved.
- **Suggestion (Pro):** warns against over-engaging; never blocks.
- **Lockout (Premium, Unlimited):** timer blocks over-engaging; the user can bypass it.
- **Unlimited tone building:** analyzes each conversation and its history, learns what she responds to and dislikes, adjusts tone per conversation. A 24/7 wingman: protects the user from messing up before the date and helps keep his masculine frame after it.

### Data Rule: Client-Side First

Store on the device whenever possible, to avoid database charges.

- History, outcomes, score and tone profiles live in app-private files on the device.
- Score and guidance are computed on the device.
- The daily analyze counter is local. Reinstalling or clearing data resets it; accepted, since it costs us nothing.
- Backup is off: history contains other people's messages.
- No sync, no D1 history tables.

There is no backend. Entitlements come from Google Play Billing (via RevenueCat) without our own accounts.

### Platform Limit: Lockout

A keyboard can disable only its own keys. It cannot disable the dating app's send button, and the user can switch keyboards. "Full lockout" means the Munch keyboard blocks input/send until the timer ends or the user bypasses it.

---

## Marketing Strategy (to discuss)

### Core Positioning

**"The keyboard that coaches you while you text."**

Not an app you open. Not a chatbot you describe situations to. It's already there, inside Tinder, inside iMessage — coaching in real time, in your language, while you're in the moment.

### Target Audience

**Primary:** Men aged 20–34, actively using dating apps (Tinder, Hinge, Bumble, Instagram DMs).  
**Secondary:** Men aged 35–45 re-entering dating after a relationship.  
**Tertiary:** Dating coaches who want a tool to recommend.

### Acquisition Channels (to prioritize)

**1. TikTok / Instagram Reels — primary organic channel**
- Screen recording demos: "Watch Munch analyze this conversation in real time"
- Before/after: bad opener vs Munch opener, ghosted thread vs Munch thread
- POV format: "POV: you have a dating coach in your keyboard"
- Controversial takes that spark comments: "Replying in under 5 minutes is killing your chances"
- Influencer partnerships: dating / self-improvement / red pill adjacent creators

**2. Reddit — community seeding**
- r/dating, r/dating_advice, r/Tinder, r/hingeapp, r/socialskills
- Genuine value posts: share the grade concept, the reply timer research, opener analysis breakdowns
- No spam — build authority first, mention Munch when relevant

**3. YouTube — longer-form**
- "I used an AI dating keyboard for 30 days" style content
- Partner with dating coaches for integration / review content

**4. App Store / Play Store SEO**
- Keywords: "dating keyboard", "texting coach", "AI dating app", "reply suggestions"
- Play Store listing: short demo video, before/after screenshots

**5. Product Hunt launch**
- Schedule for a Tuesday/Wednesday
- Build a community pre-launch list via landing page email capture

### Retention & Viral Loop

- **Grade sharing:** "I hit an A this week" card users can share to Instagram Stories (Premium+)
- **Streak notifications:** "🔥 5-day streak — keep it going"
- **Weekly report:** local notification with grade change + top tip (Premium+)
- **Referral:** free Pro week for both users when a friend installs via referral link (needs a server or Play promo codes)

### Funnel

```
TikTok / Reddit / Word of mouth
  → Landing page (munch.app or similar)
  → APK download (Phase 1) → Play Store (Phase 2)
  → Onboarding wizard (BYOK setup, ~4 min)
  → First Analyze session (aha moment)
  → 3-per-day free limit hit → upgrade prompt
  → $0.99 Pro
```

### Landing Page (Cloudflare Pages)

Must convey the core loop in 10 seconds:
- Hero: screen recording of overlay appearing inside Tinder
- "Download for Android" CTA above the fold
- 3 feature callouts (Analyze, Timer, Grade)
- "It's free — bring your own API keys" trust statement
- Email capture for iOS waitlist (builds pre-launch list)

---

## Open Questions

1. **Billing period:** are $0.99 / $9.99 / $19.99 monthly? Annual options?
2. **Payment + distribution:** Play Billing needs a Play Store listing; the current plan launches as a sideloaded APK. At $0.99, typical card fees (about 2.9% + $0.30) take about a third; Play's 15% takes far less.
3. **Unassigned old features:** scheduled replies, custom system prompts, opener generator, white-label, export, lifetime deal, managed keys.
4. **iOS:** spec lists it as a non-goal; confirm.

---

## Next Steps

1. Install the debug APK on a phone and test in real chat apps
2. Screenshot reading (Plan 3, stage 2)
3. History screen and billing (Plan 4)
4. Landing page with email capture (Plan 1)
5. TikTok content calendar

---

*Architecture spec: `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`*  
*Implementation plans: `docs/superpowers/plans/`*
