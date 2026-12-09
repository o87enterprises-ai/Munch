# Munch — Architecture Design

**Date:** 2026-12-07, revised 2026-12-08  
**Version:** 2.0

## Intent

A dating coach inside an Android keyboard. The user never leaves the conversation: copy or capture the chat, tap Analyze, get a score, advice and replies to insert. BYOK: the user's own API keys, so inference costs the builder nothing.

**Target user:** straight men on dating and messaging apps. Gender-configurable version is v2.

## Tiers

| Feature | Free | Pro | Premium | Unlimited |
|---|---|---|---|---|
| Price per month (assumed) | $0 | $0.99 | $9.99 | $19.99 |
| Analyzes per day | 3 | 10 | no cap | no cap |
| History kept on device | none | 3 days | 7 days | forever |
| Account-wide score + guidance | – | – | yes | yes |
| Reply lockout | none | suggestion | timer + bypass | timer + bypass |
| Exit advice | – | – | yes | yes |
| Bad boy openers | – | – | yes | yes |
| Per-conversation tone building | – | – | – | yes |

"No cap" means Munch adds none; the user's own Groq/Gemini quota still applies. Openers count against the daily limit.

One `Tier` enum in code is the single source of truth for this table.

## Features

- **Analyze:** score 0–100, interest level, signals, 3 replies, recommended wait, one tip.
- **History:** past analyses of the same conversation are sent as context, within the tier's retention.
- **Score + guidance (Premium+):** grade A–F and coaching tip computed on device from recorded outcomes. Premium sees only its 7 retained days.
- **Wait rule:** he waits as long as she took to reply, plus 10%, rounded up. Her time comes from timestamps in the copied text, else time since he last sent, else he picks it; always adjustable.
- **Suggestion (Pro):** shows that wait. Never blocks.
- **Lockout (Premium+):** starts after analysis, before he replies. Replies stay locked and the Munch keyboard blocks typing for that app and match until it ends. Bypass: "Reply now? This may hurt your odds."
- **Ask Munch (Premium: 3 per thread, Unlimited: no cap):** after Analyze, he types context or a question into a box inside the keyboard. Needs a match picked, since a thread is app plus match. What he says is saved with the match for the tier's history period and informs later analyses. Usable during a lockout.
- **First date reward:** a confirmed date (any tier) unlocks Date Night Dash, an original maze game.
- **Branding:** logo and colors from `web_interface/`.
- **Exit advice (Premium+):** an honest call on whether to stop replying and walk away silently, with the reason. It must be willing to say yes.
- **Bad boy openers (Premium+):** 3 confident, teasing, mischievous openers based on whatever profile detail the user copied.
- **Tone building (Unlimited):** after each analysis the model returns an updated profile of what she responds to and dislikes. It is stored per conversation and fed into the next one.

### Coaching rules (all tiers)

- If she has declined, asked him to stop or is clearly uncomfortable, no reply pushes further.
- Confidence and teasing are fine. No insults, negging, manipulation, pressure or unprompted sexual content.
- Munch only drafts. The user always sends.

## Platform limits

A keyboard disables only its own keys. It cannot disable the dating app's send button, and the user can switch keyboards. It cannot see when her message arrived or when the app's own send button was pressed, so reply times are estimates unless the text has timestamps. The match is whichever name the user picked.

## Architecture

Everything runs on the phone. No Munch server holds user data.

```
android/
  core/   pure Kotlin: tiers, quota, history, lockout, grade, prompts, parsing, Groq client
  app/    Android: IME keyboard, setup screen, encrypted key store, local storage
```

- **UI:** plain Android Views. Fewer dependencies and a lighter build than Compose.
- **Storage:** app-private JSON file for history, tone profiles and outcomes; SharedPreferences for tier, daily counter and timer. Free tier writes no conversation data.
- **Keys:** AES-GCM with a key held in Android Keystore. Never sent anywhere but the provider.
- **Backup:** off (`allowBackup=false`), since history contains other people's messages.
- **Text model:** Groq `openai/gpt-oss-120b`.
- **Input:** opt-in accessibility service reads the on-screen chat when Analyze or Opener is tapped; bubble side decides "Her" or "Me". Premium and Unlimited auto-scroll up and read the whole thread (up to about 12,000 characters, newest kept), then scroll back; Free and Pro read only the screen. Copied text is the fallback. No Gemini key needed. Google Play requires a disclosure and declaration for this use; if rejected, fall back to screenshot plus a Gemini vision model.
- **Entitlements:** Google Play Billing via RevenueCat. Until then, release builds are Free and debug builds have a tier picker.

## Distribution

Landing page on Cloudflare Pages (with email capture). APK sideload for testing; paid tiers need a Play Store listing.

## Not doing

iOS, accounts, cloud sync, a server that proxies LLM calls, auto-sending messages.

## Open

Billing period and annual pricing, privacy policy (required for Play), and whether any older ideas return (scheduled replies, prompt editing, export, white-label).
