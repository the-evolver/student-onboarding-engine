# Loom walkthrough script (~8 min). No narrated Loom has been recorded.

A silent, captioned screen recording of this flow exists (`walkthrough.webm`, made with `scripts/record-walkthrough.mjs`). It can be uploaded to Loom and narrated over.

Before recording: build + start (README), sign in as `admin`, Demo tools → **Reset demo data** (clock = 17:55 IST).

1. **Pipeline (0:30)** – six synthetic prospects; stage counts, ops stats, clock bar showing IST + send window.
2. **Enrollment (1:00)** – Demo tools → advance 5 min → *Send payment event* for STU-1001 → ENROLLED; *Replay* → DUPLICATE_IGNORED. Open Aarav: parent WhatsApp + email invite and CRO email, all DELIVERED.
3. **Quiet hours (1:00)** – clock bar **+4h** (22:00): round 1 shows nominal 22:00, effective 08:00, nothing sent. **→ next 08:00**: exactly one reminder round sent; round 2 due 12:00.
4. **Parent form (1:00)** – *Reveal parent link (demo)* (audited) → open it → bad phone shows field error → fix and submit → APK invites to parent + student. Reopen link → "already submitted". Stage = Waiting first login.
5. **First login + questionnaire (1:15)** – `/app` as `aarav` → stage Questionnaire. Answer NO → exam questions skipped → goal HEALTH → ACTIVE with Welcome + Health content. Show pinned version on student detail.
6. **Failures (1:00)** – pay for STU-1005 (Kabir): malformed phone → INVALID_PHONE; email BOUNCE → EMAIL_BOUNCED; no fallback to the known-bad number. Needs attention → resolve with reason.
7. **Controls (0:45)** – Diya: Grant trial → Pause (reason) → Resend dialog shows pause override → Audit page lists actions.
8. **Config + rules (1:00)** – Configuration: invalid window rejected, valid save → new policy version. Questionnaire: Validate & preview (12 paths); a rule on unknown Q9 blocks publish.
9. **Reliability (0:30)** – mention outbox/job design (SKIP LOCKED, leases, idempotent keys) and that `./mvnw test` covers A01–A27 incl. restart and two-worker tests; optionally kill/restart the server and show state intact.
