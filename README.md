# Student Onboarding & Engagement Engine

Spring Boot 3.5 (Java 21+) · PostgreSQL (embedded real PG 17 locally, no Docker needed) · React admin UI.

**Run:** `cd frontend && npm install && npm run build`, then `cd ../backend && ./mvnw spring-boot:run` → http://localhost:8080
**Test:** `cd backend && ./mvnw test` (52 tests incl. acceptance A01–A27, run in a non-IST JVM timezone).
**Demo creds (synthetic):** admin `admin`/`admin123`; student app `/app`: `aarav`, `diya`, `ishaan`, `anya`, `kabir`, `rohan` / `student123`.
**Deploy (free):** create a Neon Postgres, then Render → *New → Blueprint* → this repo, and paste Neon's URL as `DATABASE_URL` (`render.yaml` + `Dockerfile`; Render generates the secrets).

**Assumptions:** one program per student (renewal → 409); send window [08:00, 20:00) IST for every message; reminders every 4 h, max 3 rounds, then one CRO escalation; parent link valid 7 days; demo mode uses a persistent, monotonic simulated clock; job leases use wall time.

**Mock boundaries:** SMS/WhatsApp/email go to an in-DB mock provider with injectable failures. The payment webhook is real (HMAC), but payments are simulated. The APK URL is a **placeholder**: no APK exists, and `/app` is a labelled simulator whose login counts as first login.

**Non-demo mode:** set `.env.example` vars (real clock, no demo tools, admin-created prospects). Startup is refused while any secret is a demo default.

**Omitted:** inactivity/missed-session rules (only the missing-study-log nudge exists), app-launch telemetry, answer editing, real providers, multi-admin accounts. Walkthrough: `scripts/record-walkthrough.mjs` (captioned screen recording); `LOOM_SCRIPT.md` (narration outline).
