# Munch Plan 1: Cloudflare Backend Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Deploy a Cloudflare Worker (`munch-api`) with D1 database and KV namespace that handles user auth, session sync, outcome recording, grade computation, and coaching tips.

**Architecture:** Single Worker with typed route handlers; D1 for persistent data; KV for JWT session tokens with 7-day TTL. All routes under `/api/`. CORS open for Android client. No LLM calls — backend is data-only.

**Tech Stack:** TypeScript, Cloudflare Workers, Wrangler v3, D1 (SQLite), KV, `hono` (routing), `jose` (JWT), `bcryptjs`

**Spec:** `docs/superpowers/specs/2026-12-07-munch-keyboard-architecture-design.md`

## Global Constraints

- Worker name: `munch-api`
- D1 database name: `munch-db`
- KV namespace name: `munch-sessions`
- JWT access token TTL: 24 hours; refresh token TTL: 7 days
- KV session key format: `session:{userId}:{tokenId}`
- Grade bands: A(90+), B(75–89), C(60–74), D(45–59), F(<45)
- Recent sessions weight: last 30 days count 2×
- Outcome types (exact strings): `got_reply`, `double_text`, `ghosted`, `number`, `date`, `no_reply`
- Pattern keys (exact strings): `opener_question`, `long_reply`, `emoji_heavy`, `quick_reply`, `double_text`
- All responses: `{ success: true, ...data }` or `{ success: false, error: string }`

## Review Focus

- **Expired JWT on protected routes** — should return 401 with `{ success: false, error: "Token expired" }`, not 500
- **Duplicate email registration** — should return 400 with `{ success: false, error: "Email already registered" }`
- **Grade with zero sessions** — should return base score 50, grade "C", not divide-by-zero
- **Outcome recorded for session belonging to different user** — should return 403
- **D1 unavailable during request** — should return 503, not expose internal error details

---

## File Structure

```
workers/munch-api/
  src/
    index.ts          — Hono app, CORS middleware, route registration
    auth.ts           — /api/auth/* route handlers + JWT helpers
    sessions.ts       — /api/sessions route handlers
    outcomes.ts       — /api/outcomes route handler
    analytics.ts      — /api/analytics/* + /api/coaching/tip handlers
    profile.ts        — /api/profile GET/PUT handlers
    db.ts             — typed D1 query helpers (no raw SQL in route files)
    types.ts          — shared TypeScript interfaces
  test/
    auth.test.ts
    sessions.test.ts
    analytics.test.ts
    outcomes.test.ts
  schema.sql
  wrangler.toml
  package.json
  tsconfig.json
  vitest.config.ts
```

---

### Task 1: Project Scaffold + Wrangler Config

**Files:**
- Create: `workers/munch-api/package.json`
- Create: `workers/munch-api/tsconfig.json`
- Create: `workers/munch-api/wrangler.toml`
- Create: `workers/munch-api/vitest.config.ts`
- Create: `workers/munch-api/src/types.ts`

**Interfaces:**
- Produces: `Env` interface (consumed by all subsequent tasks)

- [ ] **Step 1: Create `package.json`**

```json
{
  "name": "munch-api",
  "version": "1.0.0",
  "scripts": {
    "dev": "wrangler dev",
    "deploy": "wrangler deploy",
    "test": "vitest run"
  },
  "dependencies": {
    "hono": "^4.0.0",
    "jose": "^5.0.0",
    "bcryptjs": "^2.4.3"
  },
  "devDependencies": {
    "@cloudflare/workers-types": "^4.0.0",
    "@cloudflare/vitest-pool-workers": "^0.5.0",
    "typescript": "^5.0.0",
    "vitest": "^1.0.0",
    "wrangler": "^3.0.0"
  }
}
```

- [ ] **Step 2: Create `wrangler.toml`** with `name = "munch-api"`, `main = "src/index.ts"`, `compatibility_date = "2024-01-01"`, a `[[d1_databases]]` block binding `DB` to `database_name = "munch-db"` with `database_id = "PLACEHOLDER"` (updated after Task 7 `wrangler d1 create`), and a `[[kv_namespaces]]` block binding `SESSIONS` with `id = "PLACEHOLDER"` (updated after Task 7 `wrangler kv namespace create`).

- [ ] **Step 3: Create `src/types.ts`** exporting: `Env` (fields: `DB: D1Database`, `SESSIONS: KVNamespace`, `JWT_SECRET: string`); `ApiResponse<T>` (fields: `success: boolean`, `error?: string`, `data?: T`); `TokenPayload` (fields: `userId: number`, `email: string`, `type: 'access' | 'refresh'`, `tokenId: string`); `DbUser`, `DbSession`, `DbOutcome`, `DbPattern` interfaces matching the schema columns in Task 2.

- [ ] **Step 4: Create `tsconfig.json`** targeting `ES2022`, `lib: ["ES2022"]`, `types: ["@cloudflare/workers-types"]`

- [ ] **Step 5: Create `vitest.config.ts`** using `@cloudflare/vitest-pool-workers` pool

- [ ] **Step 6: Run `npm install`** in `workers/munch-api/`

Expected: no errors, `node_modules/` created

- [ ] **Step 7: Commit**

```bash
git add workers/munch-api/
git commit -m "feat(backend): scaffold munch-api worker project"
```

---

### Task 2: D1 Schema

**Files:**
- Create: `workers/munch-api/schema.sql`
- Create: `workers/munch-api/src/db.ts`

**Interfaces:**
- Produces: `DbUser`, `DbSession`, `DbOutcome`, `DbPattern` types; `createUser`, `getUserByEmail`, `getUserById`, `createSession`, `getSessionsByUser`, `createOutcome`, `upsertPattern`, `getPatternsByUser` functions (all consumed by Tasks 3–6)

- [ ] **Step 1: Write failing test for `getUserByEmail`**

```typescript
// test/auth.test.ts
it('getUserByEmail returns null for missing user', async () => {
  const user = await getUserByEmail(mockDb, 'nobody@test.com');
  assert.strictEqual(user, null);
});
```

- [ ] **Step 2: Run test to verify it fails**

Run: `npm test`
Expected: FAIL — `getUserByEmail` not defined

- [ ] **Step 3: Create `schema.sql`** with exact DDL from spec

```sql
CREATE TABLE IF NOT EXISTS users (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  email TEXT UNIQUE NOT NULL,
  password_hash TEXT NOT NULL,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sessions (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  app_detected TEXT,
  chemistry_score INTEGER,
  interest_level TEXT,
  messages_analyzed INTEGER,
  wait_recommended_minutes INTEGER,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS outcomes (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  session_id INTEGER REFERENCES sessions(id) ON DELETE SET NULL,
  outcome_type TEXT NOT NULL,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS patterns (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  pattern_key TEXT NOT NULL,
  success_count INTEGER DEFAULT 0,
  fail_count INTEGER DEFAULT 0,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
  UNIQUE(user_id, pattern_key)
);
```

- [ ] **Step 4: Implement `src/db.ts`** with typed query helpers

Each function signature:
```typescript
export async function getUserByEmail(db: D1Database, email: string): Promise<DbUser | null>
export async function getUserById(db: D1Database, id: number): Promise<DbUser | null>
export async function createUser(db: D1Database, email: string, passwordHash: string): Promise<DbUser>
export async function createSession(db: D1Database, userId: number, data: Omit<DbSession, 'id' | 'user_id' | 'created_at'>): Promise<DbSession>
export async function getSessionsByUser(db: D1Database, userId: number, limit?: number): Promise<DbSession[]>
export async function createOutcome(db: D1Database, userId: number, sessionId: number | null, outcomeType: string): Promise<DbOutcome>
export async function upsertPattern(db: D1Database, userId: number, patternKey: string, success: boolean): Promise<void>
export async function getPatternsByUser(db: D1Database, userId: number): Promise<DbPattern[]>
export async function getRecentOutcomes(db: D1Database, userId: number, days: number): Promise<DbOutcome[]>
```

- [ ] **Step 5: Run test to verify it passes**

Run: `npm test`
Expected: PASS

- [ ] **Step 6: Apply schema to local D1**

Run: `wrangler d1 execute munch-db --local --file=schema.sql`
Expected: "Successfully applied migration"

- [ ] **Step 7: Commit**

```bash
git add workers/munch-api/schema.sql workers/munch-api/src/db.ts workers/munch-api/test/
git commit -m "feat(backend): D1 schema and typed query helpers"
```

---

### Task 3: Auth Routes

**Files:**
- Create: `workers/munch-api/src/auth.ts`
- Modify: `workers/munch-api/test/auth.test.ts`

**Interfaces:**
- Consumes: `getUserByEmail`, `getUserById`, `createUser` from `db.ts`; `Env`, `TokenPayload` from `types.ts`
- Produces: `authRouter` (Hono router); `signToken(payload, secret, ttl)`, `verifyToken(token, secret)`, `authMiddleware` (consumed by Tasks 4–6)

- [ ] **Step 1: Write failing tests**

```typescript
it('POST /api/auth/register creates user and returns tokens', async () => {
  const res = await app.request('/api/auth/register', {
    method: 'POST',
    body: JSON.stringify({ email: 'test@test.com', password: 'pass123' }),
    headers: { 'Content-Type': 'application/json' }
  });
  const json = await res.json();
  assert.strictEqual(res.status, 200);
  assert.ok(json.success);
  assert.ok(json.access_token);
  assert.ok(json.refresh_token);
});

it('POST /api/auth/register returns 400 for duplicate email', async () => {
  // register twice with same email
  const res = await app.request('/api/auth/register', { ... });
  assert.strictEqual(res.status, 400);
  assert.strictEqual(json.error, 'Email already registered');
});

it('POST /api/auth/login returns 401 for wrong password', async () => {
  const res = await app.request('/api/auth/login', { ... });
  assert.strictEqual(res.status, 401);
});

it('expired token returns 401 with "Token expired"', async () => {
  // sign token with ttl of -1
  const res = await protectedRoute(expiredToken);
  assert.strictEqual(res.status, 401);
  assert.strictEqual(json.error, 'Token expired');
});
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `npm test`
Expected: FAIL

- [ ] **Step 3: Implement `src/auth.ts`**

Exports:
```typescript
export async function signToken(payload: Omit<TokenPayload, 'tokenId'>, secret: string, ttlSeconds: number): Promise<string>
export async function verifyToken(token: string, secret: string): Promise<TokenPayload | null>
export const authMiddleware: MiddlewareHandler<{ Bindings: Env }>
export const authRouter: Hono<{ Bindings: Env }>
```

Routes on `authRouter`:
- `POST /register` — hash password with bcryptjs (saltRounds: 10), call `createUser`, sign access (TTL: 86400s) + refresh (TTL: 604800s) tokens, store refresh in KV as `session:{userId}:{tokenId}`
- `POST /login` — `getUserByEmail`, `bcrypt.compare`, sign tokens
- `POST /refresh` — verify refresh token from KV, issue new access token
- `GET /me` — `authMiddleware` → `getUserById`, return user object

- [ ] **Step 4: Run tests to verify they pass**

Run: `npm test`
Expected: PASS

- [ ] **Step 5: Commit**

```bash
git add workers/munch-api/src/auth.ts workers/munch-api/test/auth.test.ts
git commit -m "feat(backend): auth routes — register, login, refresh, me"
```

---

### Task 4: Session + Profile Routes

**Files:**
- Create: `workers/munch-api/src/sessions.ts`
- Create: `workers/munch-api/src/profile.ts`
- Modify: `workers/munch-api/test/sessions.test.ts`

**Interfaces:**
- Consumes: `authMiddleware`, `createSession`, `getSessionsByUser` from prior tasks
- Produces: `sessionsRouter`, `profileRouter` (consumed by Task 7 router registration)

- [ ] **Step 1: Write failing tests**

```typescript
it('POST /api/sessions saves session and returns id', async () => {
  const res = await authedRequest('/api/sessions', 'POST', {
    app_detected: 'Tinder',
    chemistry_score: 78,
    interest_level: 'high',
    messages_analyzed: 12,
    wait_recommended_minutes: 30
  });
  assert.strictEqual(res.status, 200);
  assert.ok(json.session.id);
  assert.strictEqual(json.session.chemistry_score, 78);
});

it('GET /api/sessions returns sessions for authenticated user only', async () => {
  // sessions for user A not visible to user B
  const res = await authedRequest('/api/sessions', 'GET', null, userBToken);
  assert.strictEqual(json.sessions.length, 0);
});
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `src/sessions.ts`**

```typescript
export const sessionsRouter: Hono<{ Bindings: Env }>
// POST / — authMiddleware → createSession(DB, userId, body) → { success: true, session }
// GET /  — authMiddleware → getSessionsByUser(DB, userId, limit=50) → { success: true, sessions }
```

- [ ] **Step 4: Implement `src/profile.ts`**

```typescript
export const profileRouter: Hono<{ Bindings: Env }>
// GET /  — authMiddleware → getUserById → { success: true, user: { id, email, created_at } }
// PUT /  — authMiddleware → validate body against UserPrefs, store in KV as `prefs:{userId}` JSON, no TTL
```

`UserPrefs` interface (exact fields, all optional): `defaultTimerMinutes?: 15|30|60|120`, `timerEnabled?: boolean`, `keyboardTheme?: 'dark'|'light'`. Reject unknown fields with 400.

- [ ] **Step 5: Run tests to verify they pass**

- [ ] **Step 6: Commit**

```bash
git add workers/munch-api/src/sessions.ts workers/munch-api/src/profile.ts workers/munch-api/test/sessions.test.ts
git commit -m "feat(backend): session sync and profile routes"
```

---

### Task 5: Outcomes Route

**Files:**
- Create: `workers/munch-api/src/outcomes.ts`
- Modify: `workers/munch-api/test/outcomes.test.ts`

**Interfaces:**
- Consumes: `authMiddleware`, `createOutcome`, `upsertPattern`
- Produces: `outcomesRouter`

- [ ] **Step 1: Write failing tests**

```typescript
it('POST /api/outcomes records outcome and updates pattern', async () => {
  const res = await authedRequest('/api/outcomes', 'POST', {
    session_id: 1,
    outcome_type: 'got_reply',
    pattern_keys: ['opener_question', 'quick_reply']
  });
  assert.strictEqual(res.status, 200);
  assert.ok(json.success);
});

it('POST /api/outcomes rejects invalid outcome_type', async () => {
  const res = await authedRequest('/api/outcomes', 'POST', {
    outcome_type: 'invalid_type'
  });
  assert.strictEqual(res.status, 400);
});

it('POST /api/outcomes returns 403 for session owned by another user', async () => {
  const res = await authedRequest('/api/outcomes', 'POST', {
    session_id: otherUsersSessionId,
    outcome_type: 'got_reply'
  });
  assert.strictEqual(res.status, 403);
});
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `src/outcomes.ts`**

```typescript
const VALID_OUTCOME_TYPES = ['got_reply','double_text','ghosted','number','date','no_reply'] as const;
const SUCCESS_OUTCOMES = ['got_reply','number','date'];

export const outcomesRouter: Hono<{ Bindings: Env }>
// POST / — authMiddleware → validate outcome_type → verify session ownership → 
//          createOutcome → for each pattern_key: upsertPattern(success = outcome in SUCCESS_OUTCOMES)
```

- [ ] **Step 4: Run tests to verify they pass**

- [ ] **Step 5: Commit**

```bash
git add workers/munch-api/src/outcomes.ts workers/munch-api/test/outcomes.test.ts
git commit -m "feat(backend): outcome recording with pattern tracking"
```

---

### Task 6: Analytics + Grade + Coaching Tip

**Files:**
- Create: `workers/munch-api/src/analytics.ts`
- Modify: `workers/munch-api/test/analytics.test.ts`

**Interfaces:**
- Consumes: `authMiddleware`, `getPatternsByUser`, `getRecentOutcomes`, `getSessionsByUser`
- Produces: `analyticsRouter`; `computeGrade(patterns, recentOutcomes): { score: number, letter: string, strengths: string[], improvements: string[] }`

- [ ] **Step 1: Write failing tests**

```typescript
it('computeGrade returns score 50 and grade C with no data', () => {
  const result = computeGrade([], []);
  assert.strictEqual(result.score, 50);
  assert.strictEqual(result.letter, 'C');
});

it('computeGrade weights recent outcomes 2x', () => {
  // 10 old got_reply, 10 recent got_reply → recent count doubled
  const result = computeGrade(patterns, outcomes);
  assert.ok(result.score > 70);
});

it('GET /api/analytics/grade returns grade for authenticated user', async () => {
  const res = await authedRequest('/api/analytics/grade', 'GET');
  assert.ok(json.score >= 0 && json.score <= 100);
  assert.ok(['A','B','C','D','F'].includes(json.letter));
});

it('GET /api/analytics/patterns returns breakdown', async () => {
  const res = await authedRequest('/api/analytics/patterns', 'GET');
  assert.ok(Array.isArray(json.patterns));
  assert.ok(json.patterns[0].pattern_key);
  assert.ok(typeof json.patterns[0].success_rate === 'number');
});

it('GET /api/coaching/tip returns a string tip', async () => {
  const res = await authedRequest('/api/coaching/tip', 'GET');
  assert.ok(typeof json.tip === 'string');
  assert.ok(json.tip.length > 0);
});
```

- [ ] **Step 2: Run tests to verify they fail**

- [ ] **Step 3: Implement `computeGrade` in `src/analytics.ts`**

```typescript
export function computeGrade(
  patterns: DbPattern[],
  recentOutcomes: DbOutcome[]  // last 30 days, pre-fetched
): { score: number; letter: 'A'|'B'|'C'|'D'|'F'; strengths: string[]; improvements: string[] }
```

Algorithm:
- Base score: 50
- For each pattern: `successRate = success_count / (success_count + fail_count)`; if `successRate > 0.6` add 5pts, if `< 0.3` subtract 5pts
- Recent outcomes (last 30 days): count successes × 2 weight; add `(weightedSuccesses / totalWeighted - 0.5) * 20`
- Clamp to 0–100
- Letter bands: A(90+), B(75–89), C(60–74), D(45–59), F(<45)
- Strengths: patterns with successRate > 0.6; Improvements: patterns with successRate < 0.4

- [ ] **Step 4: Implement coaching tip logic**

Static tip map keyed by worst improvement pattern. Return the tip string for the user's lowest-scoring pattern. Fallback: `"Keep logging outcomes — your coaching tip will improve as you get more data."`

- [ ] **Step 5: Implement `analyticsRouter`**

```typescript
export const analyticsRouter: Hono<{ Bindings: Env }>
// GET /analytics/grade   — authMiddleware → computeGrade → return
// GET /analytics/patterns — authMiddleware → getPatternsByUser → map to { pattern_key, success_count, fail_count, success_rate }
// GET /coaching/tip      — authMiddleware → coaching tip logic
```

- [ ] **Step 6: Run tests to verify they pass**

- [ ] **Step 7: Commit**

```bash
git add workers/munch-api/src/analytics.ts workers/munch-api/test/analytics.test.ts
git commit -m "feat(backend): grade algorithm, pattern analytics, coaching tip"
```

---

### Task 7: Main Router + CORS + Deploy

**Files:**
- Create: `workers/munch-api/src/index.ts`

**Interfaces:**
- Consumes: all routers from Tasks 3–6

- [ ] **Step 1: Implement `src/index.ts`**

```typescript
// Hono app with CORS middleware (allow all origins, all methods, Authorization header)
// Mount: authRouter at /api/auth
//        sessionsRouter at /api (guards inside router)
//        outcomesRouter at /api
//        analyticsRouter at /api
//        profileRouter at /api
// 404 handler: { success: false, error: 'Not found' }
// Unhandled error handler: { success: false, error: 'Internal server error' } (never expose message)
export default { fetch: app.fetch }
```

- [ ] **Step 2: Run all tests**

Run: `npm test`
Expected: all PASS

- [ ] **Step 3: Create D1 database and KV namespace via Wrangler**

```bash
wrangler d1 create munch-db
wrangler kv namespace create munch-sessions
```

Update `wrangler.toml` with returned `database_id` and KV `id`.

- [ ] **Step 4: Apply schema to remote D1**

Run: `wrangler d1 execute munch-db --file=schema.sql`
Expected: "Successfully applied"

- [ ] **Step 5: Set JWT_SECRET**

Run: `wrangler secret put JWT_SECRET`
Enter a 32+ character random string when prompted.

- [ ] **Step 6: Deploy**

Run: `wrangler deploy`
Expected: deployment URL printed, no errors

- [ ] **Step 7: Smoke test deployed worker**

```bash
curl -X POST https://munch-api.<account>.workers.dev/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{"email":"test@munch.dev","password":"testpass123"}'
```
Expected: `{ "success": true, "access_token": "...", "refresh_token": "..." }`

- [ ] **Step 8: Commit**

```bash
git add workers/munch-api/src/index.ts workers/munch-api/wrangler.toml
git commit -m "feat(backend): main router, CORS, deploy munch-api to Cloudflare"
```

---

### Task 8: Cloudflare Pages APK Landing Page

**Files:**
- Create: `landing/index.html`
- Create: `landing/style.css`
- Create: `landing/_headers`

**Interfaces:**
- Produces: Static Cloudflare Pages site at `munch.pages.dev` (or custom domain) with APK download link

- [ ] **Step 1: Create `landing/index.html`** — single page with: app name "Munch", tagline, feature bullets (from spec), "Download APK" button linking to the hosted APK file, "How to Install" steps (enable unknown sources → install → enable keyboard → run setup), link to Groq and Gemini signup

- [ ] **Step 2: Create `landing/_headers`** with security headers:
```
/*
  X-Frame-Options: DENY
  X-Content-Type-Options: nosniff
  Referrer-Policy: strict-origin-when-cross-origin
```

- [ ] **Step 3: Create `wrangler.toml` for Pages** (separate from Worker) or use `wrangler pages deploy landing/`

- [ ] **Step 4: Deploy**

Run: `wrangler pages deploy landing/ --project-name munch-landing`
Expected: deployment URL printed

- [ ] **Step 5: Upload APK** to Cloudflare R2 bucket (enable R2 in dashboard first) or as a Pages asset, update download link in `index.html`

- [ ] **Step 6: Commit**

```bash
git add landing/
git commit -m "feat(landing): Cloudflare Pages APK download landing page"
```
