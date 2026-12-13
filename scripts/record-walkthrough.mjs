// Records a captioned, silent walkthrough of the demo (about 2.5 minutes, 1280x800 WebM) into ./walkthrough-video/.
// Needs: app running on :8080 in demo mode, Google Chrome installed, and
//   npm i playwright-core && npx playwright-core install ffmpeg
// Run:  node scripts/record-walkthrough.mjs   (it RESETS the demo data first)
import { chromium } from 'playwright-core';
const B = 'http://localhost:8080';
const W = 1280, H = 800;
const browser = await chromium.launch({ channel: 'chrome', headless: true, slowMo: 120 });
const ctx = await browser.newContext({ viewport: { width: W, height: H }, recordVideo: { dir: 'walkthrough-video', size: { width: W, height: H } } });
const page = await ctx.newPage();
page.on('dialog', (d) => d.accept('RESET'));
const failures = [];
const pause = (ms) => page.waitForTimeout(ms);
async function cap(text, ms = 3200) {
  await page.evaluate((t) => {
    let el = document.getElementById('__cap');
    if (!el) {
      el = document.createElement('div'); el.id = '__cap';
      Object.assign(el.style, { position: 'fixed', left: '50%', bottom: '18px', transform: 'translateX(-50%)', maxWidth: '1100px',
        background: 'rgba(17,22,35,.92)', color: '#fff', font: '600 17px/1.4 system-ui,sans-serif', padding: '10px 18px',
        borderRadius: '10px', zIndex: 99999, boxShadow: '0 6px 24px rgba(0,0,0,.35)', textAlign: 'center', pointerEvents: 'none' });
      document.body.appendChild(el);
    }
    el.textContent = t;
  }, text);
  await pause(ms);
}
const T0 = Date.now();
async function scene(name, fn) { const t = Date.now(); try { await fn(); } catch (e) { failures.push(name + ': ' + String(e).slice(0, 160)); } console.log(name.padEnd(16), ((Date.now() - t) / 1000).toFixed(1) + 's'); }

await scene('intro', async () => {
  await page.goto(B + '/admin');
  await cap('Student Onboarding & Engagement Engine: demo walkthrough. All data is synthetic, messages go to a mock provider, and time is a simulated IST clock.', 5000);
  await page.fill('input[type=password]', 'admin123'); await page.click('button[type=submit]');
  await page.waitForSelector('text=Pipeline');
});
await scene('reset', async () => {
  await page.click('nav >> text=Demo tools');
  await cap('Demo tools: reset to the seeded scenario. The clock goes to 17:55 IST today.');
  await page.click('text=Reset demo data…'); await page.waitForSelector('.activity-item.ok >> text=reset');
  await page.fill('input.sm[type=number]', '5'); await page.click('button:has-text("Advance by")'); await page.waitForSelector('.activity-item.ok >> text=advance');
  await cap('Clock advanced to 18:00 IST, inside the 08:00–20:00 send window.');
});
await scene('payment', async () => {
  await page.locator('text=Simulate payment webhook').scrollIntoViewIfNeeded();
  await cap('Simulate an HMAC-signed payment webhook for STU-1001 (Aarav).');
  await page.click('button:has-text("Send payment event")'); await page.waitForSelector('.activity >> text=ENROLLED');
  await cap('Result: ENROLLED. Now replay the same event id…');
  await page.click('button:has-text("Replay last event")'); await page.waitForSelector('.activity >> text=DUPLICATE_IGNORED');
  await page.locator('.activity').scrollIntoViewIfNeeded();
  await cap('…DUPLICATE_IGNORED: the replay creates no second enrollment and no duplicate messages.', 3800);
});
await scene('pipeline', async () => {
  await page.click('nav >> text=Pipeline'); await page.waitForSelector('text=Aarav Sharma'); await pause(1500);
  await cap('Pipeline: Aarav is now "Waiting parent form", with the next action and when it is due.');
  await page.click('text=Aarav Sharma'); await page.waitForSelector('text=Notifications by recipient');
  await page.locator('h3:has-text("Notifications by recipient")').scrollIntoViewIfNeeded();
  await cap('Invitations went to the parent on WhatsApp and email, plus an alert to the CRO. Every message is shown with its attempts.', 4200);
});
await scene('quiet hours', async () => {
  await page.click('button:has-text("+4h")'); await page.waitForSelector('text=quiet hours');
  await page.locator('h3:has-text("Scheduled jobs")').scrollIntoViewIfNeeded();
  await cap('It is now 22:00 IST, in quiet hours. Reminder round 1 was due at 22:00 but is deferred to 08:00. Nothing was sent.', 4500);
  await page.click('button:has-text("Next 08:00")'); await page.waitForSelector('text=Form reminder');
  await page.locator('h3:has-text("Scheduled jobs")').scrollIntoViewIfNeeded();
  await cap('At 08:00 exactly one reminder round is sent, and round 2 is scheduled 4 hours later (12:00).', 4200);
});
await scene('parent form', async () => {
  await page.evaluate(() => window.scrollTo(0, 0));
  await cap('Reveal the parent link. This is demo-only and audited, because real links stay redacted.');
  await page.click('text=Reveal parent link (demo)');
  const link = await page.locator('.notice a').getAttribute('href');
  await pause(1500);
  await page.goto(link); await page.waitForSelector('text=Student onboarding');
  await cap('The parent opens the tokenised form. Only the token identifies the student.');
  await page.fill('label:has-text("full name") input', 'Aarav Sharma');
  await page.fill('input[placeholder="+91 98xxxxxxxx"] >> nth=0', '+91 99000 00201');
  await page.fill('input[placeholder="+91 98xxxxxxxx"] >> nth=1', '12345');
  await page.fill('input[type=email]', 'neha.sharma@example.test');
  await page.check('input[type=checkbox]'); await page.click('button[type=submit]');
  await page.waitForSelector('text=international format');
  await cap('Invalid input gets field-level errors and changes nothing.');
  await page.fill('input[placeholder="+91 98xxxxxxxx"] >> nth=1', '+91 99000 00101'); await page.click('button[type=submit]');
  await page.waitForSelector("text=We've sent the app download link");
  await cap('Submitted. The APK link goes to both parent and student. (The APK URL is a placeholder; no real APK exists.)', 4200);
  await page.goto(link); await page.waitForSelector('text=already been submitted');
  await cap('Reopening the link: already submitted. One transition, no duplicate messages.');
});
await scene('student app', async () => {
  await page.goto(B + '/app');
  await cap('Student app SIMULATOR (stands in for the Android app). An authenticated login counts as the first login.');
  await page.fill('input >> nth=0', 'aarav'); await page.fill('input[type=password]', 'student123'); await page.click('button[type=submit]');
  await page.waitForSelector('text=competitive exam');
  await cap('The adaptive questionnaire starts. Answer NO to "preparing for an exam"…');
  await page.click('button:has-text("no")'); await page.waitForSelector('text=main goal');
  await cap('…so the exam questions are skipped and we go straight to the main goal.');
  await page.click('button:has-text("health")'); await page.waitForSelector('text=onboarding complete');
  await cap('Done: the student is ACTIVE, with content chosen by the rules (Welcome + Health). Daily study logging is now available.', 4200);
});
await scene('student detail', async () => {
  await page.goto(B + '/admin'); await page.waitForSelector('text=Aarav Sharma');
  await page.click('text=Aarav Sharma'); await page.waitForSelector('text=Questionnaire (version');
  await cap('Admin view: the full stage timeline, from payment to parent form to first login to active.');
  await page.locator('h3:has-text("Questionnaire (version")').scrollIntoViewIfNeeded();
  await cap('The answers are pinned to the questionnaire version the student started on.');
});
await scene('failures', async () => {
  await page.click('nav >> text=Demo tools');
  await page.selectOption('select >> nth=0', 'STU-1005');
  await cap('Kabir (STU-1005) has a malformed parent phone and an email address that hard-bounces. Enroll him…');
  await page.click('button:has-text("Send payment event")'); await page.waitForSelector('.activity >> text=STU-1005');
  await page.click('button:has-text("Run due work now")'); await pause(1200);
  await page.click('nav >> text=Needs attention'); await page.waitForSelector('.issue >> text=EMAIL_BOUNCED');
  await cap('Both problems land in Needs attention, with details. There is no fallback to a number already known to be bad.', 4500);
  await page.click('button:has-text("Resolve…") >> nth=0');
  await page.fill('.modal textarea', 'CRO called the family; a new email address will be collected');
  await cap('Resolving requires a reason, and it is audited.');
  await page.click('.modal button:has-text("Resolve")'); await pause(1200);
});
await scene('outbox', async () => {
  await page.click('nav >> text=Outbox'); await page.click('button:has-text("Mock provider")'); await page.waitForSelector('text=[redacted]');
  await cap('Mock provider: what was actually "sent". Parent links are redacted unless explicitly revealed.');
});
await scene('controls', async () => {
  await page.click('nav >> text=Pipeline'); await page.click('text=Diya Patel'); await page.waitForSelector('text=Grant trial');
  await cap('Admin controls on Diya: grant a trial (idempotent)…');
  await page.click('button:has-text("Grant trial")'); await page.waitForSelector('text=Waiting parent form');
  await page.click('button:has-text("Pause")'); await page.fill('.modal textarea', 'Family travelling this week');
  await cap('…pause with a reason (no automatic messages while paused)…');
  await page.click('.modal button:has-text("Pause")'); await page.waitForSelector('text=paused since');
  await page.click('button:has-text("Resend current step")'); await page.waitForSelector('text=send anyway');
  await cap('…and a manual resend needs a reason, confirmation and an explicit pause override. It never changes reminder counters.', 4500);
  await page.click('.modal button:has-text("Cancel")');
});
await scene('config', async () => {
  await page.click('nav >> text=Configuration'); await page.waitForSelector('text=Send window');
  const open = page.locator('label:has-text("Window opens") input');
  await open.fill('21:00'); await page.click('button:has-text("Save new version")');
  await page.waitForSelector('text=windowStart must be before windowEnd');
  await cap('Configuration is validated: an inverted send window is rejected.');
  await open.fill('08:00'); await page.click('button:has-text("Save new version")'); await page.waitForSelector('text=Saved as policy version');
  await cap('A valid save creates a new policy version. Pending reminders are recomputed and history is untouched.');
});
await scene('questionnaire', async () => {
  await page.click('nav >> text=Questionnaire'); await page.waitForSelector('text=Content cards');
  await cap('Questionnaire rules: an editable DSL such as "Q4 = BUSINESS", "Q1 = YES AND Q2 IN (JEE, NEET)".');
  await page.click('button:has-text("Validate & preview paths")'); await page.waitForSelector('text=distinct paths');
  await page.locator('h3:has-text("Preview")').scrollIntoViewIfNeeded();
  await cap('Preview lists every distinct path: which questions are asked and which content is shown.', 4200);
  await page.evaluate(() => window.scrollTo(0, 0));
  await page.locator('table.edit input[placeholder=always] >> nth=0').fill('Q9 = YES');
  await page.click('button:has-text("Save draft")'); await page.click('button:has-text("Publish draft")');
  await page.waitForSelector('text=Cannot publish');
  await cap('A rule referencing an unknown question cannot be published. Live sessions are never affected.', 4200);
  await page.click('button:has-text("Discard draft")'); await pause(800);
});
await scene('audit', async () => {
  await page.click('nav >> text=Audit'); await page.waitForSelector('text=Audit log');
  await cap('Every admin action is in the audit log.');
  await cap('Reliability is covered by tests (./mvnw test): DB job queue with SKIP LOCKED + leases, idempotent keys, retries, and restart safety. Acceptance tests A01–A27 pass.', 6000);
});
const video = page.video();
await ctx.close();
console.log('video:', await video.path());
console.log('scene failures:', failures.length ? failures : 'none');
await browser.close();
