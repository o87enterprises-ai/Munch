# Munch — Phase 2 Handoff: Profit Model & Marketing Strategy

**Date:** 2026-12-07  
**Status:** Architecture + implementation plans complete. Phase 1 (build) in progress. This doc covers Phase 2 planning.

---

## Where We Are

Phase 1 deliverables are fully designed and planned:
- Cloudflare Workers backend (auth, sessions, analytics, grade) — Plan 1
- Android app + BYOK onboarding wizard — Plan 2
- Custom keyboard + overlay + AI pipeline — Plan 3
- Pattern tracking + grade + coaching — Plan 4

The app is free, keyboard-first, BYOK, and ships on Android. The free tier works indefinitely on Groq + Gemini free quotas.

---

## Phase 2: Profit Model

The goal is to monetize without breaking the core value proposition (free, private, keyboard-first). The model that fits this product is **freemium with a hard free tier** — the free experience is real and useful, premium removes friction and unlocks power features.

### Tier Structure (to finalize pricing in discussion)

---

#### Free Tier — Always Free

**Who it's for:** New users, casual use, guys who want to try it before paying.

**What's included:**
- Full keyboard + overlay (the core product)
- Up to **5 Analyze sessions per day** (enforced client-side, backed by D1 counter)
- Reply timer with lockout
- Draft + tap-to-insert replies
- Basic interest score
- Last 7 days of session history
- **Grade unlocked after 10 sessions** (not 3)
- 1 coaching tip per week

**What's not included:**
- Unlimited analyzes
- Scheduled replies (notification scheduling)
- Pattern tracking breakdown screen
- Grade dashboard with strengths/improvements
- Custom system prompts
- Cloud sync / multi-device

**BYOK remains free on all tiers** — users always bring their own keys. This is a feature, not a limitation.

---

#### Pro — *[Price TBD]*

**Who it's for:** Regular users, guys actively dating on 1–3 apps.

**What's added over Free:**
- **Unlimited Analyze sessions**
- **Scheduled replies** (AlarmManager + QStash)
- **Full pattern tracking** breakdown screen
- **Grade dashboard** (unlocks after 3 sessions instead of 10)
- **Weekly coaching tip** (instead of monthly)
- **14 days history**
- Cloud sync (single device restore)

**Suggested price range to discuss:** $4.99–$7.99/month or $39–$49/year

---

#### Premium — *[Price TBD]*

**Who it's for:** Power users, guys on multiple apps, guys who want the full coaching experience.

**What's added over Pro:**
- **Unlimited history**
- **Custom system prompts** (edit the AI persona, scoring rubric, draft style)
- **Multi-device sync** (up to 3 devices)
- **Advanced analytics** — weekly trend charts, best day/time to reply, app-by-app breakdown
- **Opener generator** tab in keyboard (cold approach, not reply mode)
- **Priority coaching tips** (daily instead of weekly)
- **Early access** to new features

**Suggested price range to discuss:** $9.99–$14.99/month or $79–$99/year

---

#### Unlimited — *[Price TBD]*

**Who it's for:** Heavy users, dating coaches, resellers, guys who want zero limits and to support the product.

**What's added over Premium:**
- **Unlimited devices**
- **White-label keyboard** (custom name, color, icon — for coaches selling to clients)
- **Bulk session export** (CSV/JSON)
- **API access** to their own analytics data
- **Lifetime deal option** (one-time purchase, discussed separately)
- Direct support

**Suggested price range to discuss:** $19.99–$24.99/month or $149–$199/year

---

### Enforcement Architecture

Tier enforcement is **backend-enforced, client-aware**:

1. JWT token payload includes `subscription_tier: 'free' | 'pro' | 'premium' | 'unlimited'`
2. Backend enforces: session count limits, feature flags on API responses
3. Android app reads tier from token and shows/hides features accordingly
4. Free tier session counter: `D1` table `daily_usage(user_id, date, analyze_count)`; Worker checks before returning analysis
5. Payment provider (to decide): **RevenueCat** (Android in-app purchase wrapper, free up to $2.5k/month revenue) or **Stripe** (web checkout, simpler for web-first funnel)

---

### BYOK and Paid Tiers

BYOK stays free across all tiers — it's a trust and privacy signal, not a cost-saving measure to wall off. The option to use **Munch-managed keys** (we pay for inference, users don't configure anything) could be a Pro/Premium add-on at a slightly higher price point. This is worth discussing as a "zero friction" upsell for users who don't want to manage keys.

---

## Marketing Strategy (to discuss)

### Core Positioning

**"The keyboard that coaches you while you text."**

Not an app you open. Not a chatbot you describe situations to. It's already there, inside Tinder, inside iMessage — coaching in real time, in your language, while you're in the moment.

### Target Audience

**Primary:** Men aged 20–34, actively using dating apps (Tinder, Hinge, Bumble, Instagram DMs).  
**Secondary:** Men aged 35–45 re-entering dating after a relationship.  
**Tertiary:** Dating coaches who want a tool to recommend or white-label.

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

- **Grade sharing:** "I hit an A this week" card users can share to Instagram Stories
- **Streak notifications:** "🔥 5-day streak — keep it going"
- **Weekly report:** push notification with grade change + top tip
- **Referral:** free Pro week for both users when a friend installs via referral link

### Funnel

```
TikTok / Reddit / Word of mouth
  → Landing page (munch.app or similar)
  → APK download (Phase 1) → Play Store (Phase 2)
  → Onboarding wizard (BYOK setup, ~4 min)
  → First Analyze session (aha moment)
  → 5-session free tier hit → upgrade prompt
  → Pro subscription
```

### Landing Page (Cloudflare Pages — already in Plan 1)

Must convey the core loop in 10 seconds:
- Hero: screen recording of overlay appearing inside Tinder
- "Download for Android" CTA above the fold
- 3 feature callouts (Analyze, Timer, Grade)
- "It's free — bring your own API keys" trust statement
- Email capture for iOS waitlist (builds pre-launch list)

---

## Open Questions for Discussion

1. **Pricing:** What are the exact price points for Pro, Premium, Unlimited? Monthly and annual.
2. **Payment provider:** RevenueCat (in-app, simpler for Android) vs Stripe (web checkout, more control)?
3. **Munch-managed keys add-on:** Offer as a paid upgrade so users don't need BYOK at all?
4. **iOS:** Timeline for iOS version? Custom keyboard is severely limited on iOS — does it make sense, or is Android-only the right long-term call?
5. **Dating coach white-label (Unlimited tier):** How much customization, and is there a separate B2B pricing track?
6. **Lifetime deal:** One-time price option — yes or no? Good for initial cash injection, but sets expectations.
7. **Free tier limits:** 5 analyzes/day — is that enough to show value before the paywall hits?

---

## Next Steps

1. Discuss and lock in pricing for all 4 tiers
2. Decide on payment provider (RevenueCat recommended for Android-first)
3. Implement tier enforcement in Plan 1 backend (D1 daily counter + tier field on JWT)
4. Add `subscription_tier` column to `users` table in schema
5. Wire upgrade prompts into Android UI (Plan 2/3 screens)
6. Build landing page with email capture (Plan 1 Task 8)
7. Plan TikTok content calendar for launch

---

*Architecture spec: `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`*  
*Implementation plans: `docs/superpowers/plans/`*
