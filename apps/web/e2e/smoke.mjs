import { chromium } from "playwright";

/**
 * End-to-end smoke test of the web BFF against a REAL API (ADR-057). Not in CI yet: it needs
 * the API, its database and the web app running. It seeds its own data with unique e-mails.
 *
 *   NEXUS_E2E_WEB=http://127.0.0.1:13000 NEXUS_E2E_API=http://127.0.0.1:18080 npm run e2e
 *
 * With NEXUS_E2E_MAILPIT=http://127.0.0.1:8025 (the Mailpit the API sends to), it also follows the
 * links in the account e-mails.
 *
 * The API must run with NEXUS_FORWARD_HEADERS=native and NEXUS_TRUSTED_PROXIES matching the
 * web app's address. The last check locks login from this machine for about a minute; skip it
 * with NEXUS_E2E_SKIP_RATE_LIMIT=true. Uses the installed Chrome (no browser download).
 */
const WEB = process.env.NEXUS_E2E_WEB ?? "http://127.0.0.1:3000";
const API = process.env.NEXUS_E2E_API ?? "http://127.0.0.1:8080";
const run = Date.now().toString(36);
const ALICE = `alice-${run}@e2e.test`, BOB = `bob-${run}@e2e.test`, CAROL = `carol-${run}@e2e.test`;

async function api(path, body, token) {
  const headers = { "Content-Type": "application/json" };
  if (token) headers.Authorization = "Bearer " + token;
  const r = await fetch(API + path, { method: "POST", headers, body: JSON.stringify(body) });
  if (!r.ok) throw new Error(`seed ${path} -> ${r.status}`);
  return r.status === 204 ? null : r.json();
}
for (const email of [ALICE, BOB, CAROL]) await api("/auth/register", { email, password: "s3cret1234", displayName: email });
const seedToken = (await api("/auth/login", { email: ALICE, password: "s3cret1234" })).accessToken;
const org = await api("/organizations", { name: "Acme " + run, slug: "e2e-" + run }, seedToken);
await api(`/organizations/${org.id}/members`, { email: BOB, role: "MEMBER" }, seedToken);
const PRJ = (await api("/projects", { organizationId: org.id, name: "Web shop", key: "WEB", visibility: "ORGANIZATION" }, seedToken)).id;
const ISS = (await api("/issues", { projectId: PRJ, title: "Checkout button misaligned", description: "<script>alert(1)</script> on Safari" }, seedToken)).id;

const results = [];
const check = (name, ok, detail = "") => { results.push({ name, ok }); console.log((ok ? "PASS " : "FAIL ") + name + (detail ? " - " + detail : "")); };
const browser = await chromium.launch({ channel: "chrome" });

async function signIn(email) {
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  await page.goto(WEB + "/login");
  await page.fill("input[name=email]", email);
  await page.fill("input[name=password]", "s3cret1234");
  await page.click("button:has-text('Sign in')");
  try {
    await page.waitForURL("**/dashboard", { timeout: 15_000 });
  } catch {
    const alert = await page.locator(".error[role=alert]").allTextContents();
    throw new Error(`sign-in of ${email} did not reach /dashboard (on ${page.url()}, alert: ${JSON.stringify(alert)})`);
  }
  return { ctx, page };
}

// 1. no session -> login, with a safe next
{
  const ctx = await browser.newContext(); const page = await ctx.newPage();
  await page.goto(WEB + "/projects/" + PRJ);
  check("unauthenticated page redirects to /login with next", page.url() === WEB + "/login?next=%2Fprojects%2F" + PRJ, page.url());
  await page.fill("input[name=email]", ALICE); await page.fill("input[name=password]", "wrong-password");
  await page.click("button:has-text('Sign in')");
  await page.waitForSelector(".error[role=alert]");
  check("wrong password shows the generic message", (await page.textContent(".error[role=alert]")).includes("E-mail or password is wrong"));
  check("the e-mail is kept after a failed attempt", (await page.inputValue("input[name=email]")) === ALICE);
  await ctx.close();
}

// 2. login, cookies, listing
const alice = await signIn(ALICE);
{
  const cookies = await alice.ctx.cookies();
  const session = ["nx_at", "nx_rt", "nx_sid"].map(name => cookies.find(c => c.name === name));
  check("session cookies are httpOnly + SameSite=Strict", session.every(c => c && c.httpOnly && c.sameSite === "Strict"));
  const visible = await alice.page.evaluate(() => document.cookie);
  check("page JavaScript cannot read the tokens", !visible.includes("nx_at") && !visible.includes("nx_rt"), JSON.stringify(visible));
  await alice.page.goto(WEB + "/projects");
  check("projects page lists the project", (await alice.page.textContent("main")).includes("Web shop"));
  await alice.page.click(`a[href="/projects/${PRJ}"]`);
  await alice.page.waitForURL("**/projects/" + PRJ);
  check("project page lists the issue", (await alice.page.textContent(".issue-list")).includes("Checkout button misaligned"));
  await alice.page.fill("input[name=q]", "nothing-matches-this"); await alice.page.click("button:has-text('Search')");
  await alice.page.waitForURL((url) => url.searchParams.get("q") === "nothing-matches-this");
  check("search filters the list", (await alice.page.textContent("main")).includes("No issues match"));
  await alice.page.selectOption("select[name=status]", "DONE"); await alice.page.fill("input[name=q]", "");
  await alice.page.click("button:has-text('Search')");
  await alice.page.waitForURL((url) => url.searchParams.get("status") === "DONE");
  check("the status filter hides an open issue", !(await alice.page.textContent("main")).includes("Checkout button misaligned"));
  await alice.page.click(".tabs >> text=Open");
  await alice.page.waitForSelector(".issue-list >> text=Checkout button misaligned");
  check("the Open tab clears the status filter", (await alice.page.inputValue("select[name=status]")) === "");
  await alice.page.click(".tabs >> text=Closed");
  await alice.page.waitForURL((url) => url.searchParams.get("view") === "closed");
  await alice.page.waitForSelector("text=No issues match");
  check("the Closed tab has no open issue", !(await alice.page.textContent(".issue-list")).includes("Checkout button misaligned"));
}

// 3. user text is text (ADR-016)
{
  let dialog = false; alice.page.on("dialog", d => { dialog = true; d.dismiss(); });
  await alice.page.goto(WEB + "/issues/" + ISS);
  const value = await alice.page.textContent(".issue-description");
  check("a <script> in a description is shown as text and never runs", value.includes("<script>alert(1)</script>") && !dialog);
}

// 4. create an issue
{
  await alice.page.goto(WEB + "/projects/" + PRJ);
  await Promise.all([alice.page.waitForURL("**/issues/new"), alice.page.click("text=New issue")]);
  await alice.page.fill("input[name=title]", "Created from the web");
  await Promise.all([alice.page.waitForURL(/\/issues\/[0-9a-f-]{36}$/), alice.page.click("text=Create issue")]);
  check("creating an issue lands on it", (await alice.page.textContent("h1")).includes("Created from the web"));
}

// 5. 409: two people edit the same issue
const bob = await signIn(BOB);
{
  await alice.page.goto(WEB + "/issues/" + ISS);
  await bob.page.goto(WEB + "/issues/" + ISS);
  await alice.page.click("button:has-text('Edit')"); await bob.page.click("button:has-text('Edit')");
  await bob.page.fill("input[name=title]", "Checkout button misaligned on Safari 18");
  await bob.page.click("button:has-text('Save')");
  await bob.page.waitForSelector("text=Version 1");
  await bob.page.waitForSelector("button:has-text('Edit')");   // reading again: the save closed the editor
  await bob.page.waitForTimeout(3_000);                        // long enough for the event of bob's own save
  check("your own save is not announced as someone else's", await bob.page.locator(".notice").count() === 0);
  check("first save wins (version 0 -> 1)", (await bob.page.textContent("h1")).includes("Safari 18"));

  await alice.page.fill("input[name=title]", "Checkout button overlaps the total");
  await alice.page.fill("textarea[name=description]", "Also on iOS");
  await alice.page.click("button:has-text('Save')");
  await alice.page.waitForSelector(".conflict[role=alert]");
  const banner = await alice.page.textContent(".conflict[role=alert]");
  check("the second save gets the conflict banner", banner.includes("Someone else changed this issue") && banner.includes("version 1"));
  check("the clashing field is named with both values", banner.includes("title") && banner.includes("Safari 18") && banner.includes("overlaps the total"));
  check("the user's changes are kept in the form", (await alice.page.inputValue("input[name=title]")) === "Checkout button overlaps the total" && (await alice.page.inputValue("textarea[name=description]")) === "Also on iOS");
  await Promise.all([alice.page.waitForSelector("text=Version 2"), alice.page.click("text=Save on top of the new version")]);
  await alice.page.waitForSelector(".conflict", { state: "detached" });
  check("the conflict banner goes away after the save", await alice.page.locator("button:has-text('Edit')").count() === 1);
  check("saving on top of the new version succeeds (version 2)", (await alice.page.textContent("h1")).includes("overlaps the total"));
  const apiIssue = await (await fetch(API + "/issues/" + ISS, { headers: { Authorization: "Bearer " + (await alice.ctx.cookies()).find(c => c.name === "nx_at").value } })).json();
  check("the database has the merged result", apiIssue.version === 2 && apiIssue.description === "Also on iOS" && apiIssue.title === "Checkout button overlaps the total", JSON.stringify({ v: apiIssue.version, t: apiIssue.title }));
}


// 5b. realtime (ROADMAP 11.3, ADR-058): ids over SSE, the page refetches
{
  // A fresh API token for Bob each time (with short tokens, a cookie read earlier may have expired).
  const bobToken = async () => (await api("/auth/login", { email: BOB, password: "s3cret1234" })).accessToken;
  await alice.page.goto(WEB + "/projects/" + PRJ);
  await alice.page.waitForSelector("[data-live=live]", { timeout: 10_000 });
  check("the project page goes live", true);
  await alice.page.evaluate(() => { window.__noReload = true; });
  await api("/issues", { projectId: PRJ, title: "Pushed by realtime " + run }, await bobToken());
  await alice.page.waitForSelector("text=Pushed by realtime " + run, { timeout: 10_000 });
  check("another user's new issue appears without a reload", await alice.page.evaluate(() => window.__noReload === true));

  await alice.page.goto(WEB + "/issues/" + ISS);
  await bob.page.goto(WEB + "/issues/" + ISS);
  await alice.page.click("button:has-text('Edit')");
  await alice.page.fill("input[name=title]", "Alice is typing this");
  await alice.page.fill("textarea[name=body]", "<b>From Alice</b>");
  await alice.page.click("button:text-is('Comment')");
  await alice.page.waitForSelector(".comment");
  check("a comment is shown as plain text", (await alice.page.textContent(".comment .post-body")) === "<b>From Alice</b>");
  await bob.page.waitForSelector(".comment", { timeout: 10_000 });
  check("a comment reaches the other person without a reload", (await bob.page.textContent(".comment")).includes("From Alice"));
  await bob.page.fill("textarea[name=body]", "From Bob " + run);
  await bob.page.click("button:text-is('Comment')");
  await alice.page.waitForSelector("text=From Bob " + run, { timeout: 10_000 });
  check("adding and receiving comments keeps the unsaved edit and announces nothing",
    (await alice.page.inputValue("input[name=title]")) === "Alice is typing this" && await alice.page.locator(".notice").count() === 0);
  check("each comment appears once", await alice.page.locator(".comment").count() === 2 && await bob.page.locator(".comment").count() === 2);
  // labels: changed by bob, applied on alice's page without touching her edit
  await api(`/projects/${PRJ}/labels`, { name: "bug", color: "#D73A4A" }, (await api("/auth/login", { email: ALICE, password: "s3cret1234" })).accessToken);
  await bob.page.reload();
  await bob.page.click("text=Change labels");
  await bob.page.check(".picker label:has-text('bug') input");
  await bob.page.waitForSelector(".label-set >> text=bug");
  await alice.page.waitForFunction(() => !document.querySelector(".label-set").textContent.includes("None"), null, { timeout: 10_000 });
  check("a label change arrives without a reload, keeps the unsaved edit and announces nothing",
    (await alice.page.inputValue("input[name=title]")) === "Alice is typing this" && await alice.page.locator(".notice").count() === 0);

  // comments: only the author's own, the same one edited in two windows, and delete
  check("only your own comments can be edited or deleted", await bob.page.locator("[aria-label='Edit comment']").count() === 1
    && await bob.page.locator("[aria-label='Delete comment']").count() === 1);
  const bob2 = await bob.ctx.newPage();
  await bob2.goto(WEB + "/issues/" + ISS);
  await bob.page.click("[aria-label='Edit comment']");
  await bob.page.fill("textarea[name=edited]", "From window 1");
  await bob2.click("[aria-label='Edit comment']");
  await bob2.fill("textarea[name=edited]", "From window 2");
  await bob2.click("button:has-text('Save comment')");
  await alice.page.waitForSelector("text=From window 2", { timeout: 10_000 });   // so window 1 got the live update too
  await bob.page.waitForTimeout(1_500);
  await bob.page.click("button:has-text('Save comment')");
  await bob.page.waitForSelector(".post-edit .conflict");
  check("an edit never overwrites a newer one unseen, even after a live update",
    (await bob.page.textContent(".quoted")) === "From window 2" && (await bob.page.inputValue("textarea[name=edited]")) === "From window 1");
  await bob.page.click("button:has-text('Replace with my text')");
  await alice.page.waitForSelector("text=From window 1", { timeout: 10_000 });
  check("after seeing it, the author can replace it", !(await alice.page.textContent(".issue-comments")).includes("From window 2"));
  await bob2.waitForSelector("text=From window 1", { timeout: 10_000 });
  await bob2.click("[aria-label='Edit comment']");
  await bob2.fill("textarea[name=edited]", "Still writing this");
  await bob.page.click("[aria-label='Delete comment']");
  check("deleting asks first", await bob.page.locator(".comment").count() === 2);
  await bob.page.click("button:has-text('Yes, delete')");
  await alice.page.waitForFunction(() => document.querySelectorAll(".comment").length === 1, null, { timeout: 10_000 });
  await bob2.waitForTimeout(1_500);
  check("text being written survives the comment's deletion elsewhere", (await bob2.inputValue("textarea[name=edited]")) === "Still writing this");
  await bob2.click("button:has-text('Save comment')");
  await bob2.waitForSelector("text=This comment was deleted");
  check("saving a deleted comment says so and keeps the text", (await bob2.inputValue("textarea[name=edited]")) === "Still writing this");
  await bob2.close();
  check("after all that, the unsaved issue edit is still there", (await alice.page.inputValue("input[name=title]")) === "Alice is typing this");

  const patch = await fetch(API + "/issues/" + ISS, { method: "PATCH", headers: { "Content-Type": "application/json", Authorization: "Bearer " + (await bobToken()) }, body: JSON.stringify({ description: "Changed by Bob " + run, expectedVersion: 2 }) });
  check("(setup) bob edits the issue", patch.ok, String(patch.status));
  await alice.page.waitForSelector("text=has changed since you opened it", { timeout: 10_000 });
  check("the issue page announces the change instead of applying it", (await alice.page.inputValue("input[name=title]")) === "Alice is typing this");
  await alice.page.click("button:has-text('Reload')");
  await alice.page.waitForFunction((t) => document.querySelector(".issue-description")?.textContent === t, "Changed by Bob " + run, { timeout: 10_000 });
  check("Reload shows the new version", true);

  const carol = await signIn(CAROL);
  const seen = carol.page.evaluate((url) => new Promise((resolve) => {
    const events = [];
    const source = new EventSource(url);
    source.addEventListener("activity", () => events.push("activity"));
    source.addEventListener("end", (e) => { events.push("end:" + e.data); source.close(); });
    setTimeout(() => { source.close(); resolve(events); }, 4_000);
  }), "/events/projects/" + PRJ);
  await new Promise(r => setTimeout(r, 1_000));
  await api("/issues", { projectId: PRJ, title: "Carol must not hear about this" }, await bobToken());
  const carolEvents = await seen;
  check("another organization's user is refused and receives no activity", carolEvents.length === 1 && carolEvents[0].startsWith("end:") && carolEvents[0].includes("refused"), JSON.stringify(carolEvents));
  await carol.ctx.close();

  if (process.env.NEXUS_E2E_SHORT_TOKENS === "true") {
    // The API runs with 1-minute tokens: the stream ends before exp, EventSource reconnects through proxy.ts.
    await alice.page.goto(WEB + "/projects/" + PRJ);
    await alice.page.waitForSelector("[data-live=live]");
    await alice.page.evaluate(() => { window.__noReload = true; });
    await new Promise(r => setTimeout(r, 80_000));
    await api("/issues", { projectId: PRJ, title: "After the token expired " + run }, (await api("/auth/login", { email: BOB, password: "s3cret1234" })).accessToken);
    await alice.page.waitForSelector("text=After the token expired " + run, { timeout: 15_000 });
    check("live updates survive the access token's expiry (reconnect)", await alice.page.evaluate(() => window.__noReload === true));
  }
}

// 6. expired access token + 5 parallel pages: one refresh, session survives
{
  const expired = "e30." + Buffer.from(JSON.stringify({ exp: 1 })).toString("base64url") + ".sig";
  const before = (await alice.ctx.cookies()).find(c => c.name === "nx_rt").value;
  await alice.ctx.addCookies([{ name: "nx_at", value: expired, url: WEB, httpOnly: true, sameSite: "Strict" }]);
  const pages = await Promise.all([1, 2, 3, 4, 5].map(() => alice.ctx.newPage()));
  const statuses = await Promise.all(pages.map(p => p.goto(WEB + "/projects/" + PRJ).then(r => r.status())));
  const urls = pages.map(p => p.url());
  check("5 concurrent pages with an expired token all load", statuses.every(s => s === 200) && urls.every(u => u.includes("/projects/" + PRJ)), JSON.stringify(statuses));
  const after = (await alice.ctx.cookies()).find(c => c.name === "nx_rt").value;
  check("the refresh token was rotated", after !== before);
  const again = await alice.ctx.newPage();
  await alice.ctx.addCookies([{ name: "nx_at", value: expired, url: WEB, httpOnly: true, sameSite: "Strict" }]);
  // alice.page's live stream started BEFORE the refresh, the 5 pages' after it: 6 streams if the
  // per-browser budget reset on rotation, i.e. every HTTP/1.1 connection Chrome allows per host.
  const loaded = await again.goto(WEB + "/projects", { timeout: 15_000 }).then(() => true, () => false);
  check("a refresh does not grant another stream budget: the next page still loads", loaded);
  check("the family was NOT revoked (a later refresh still works)", again.url() === WEB + "/projects");
  const reuse = await fetch(API + "/auth/refresh", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ refreshToken: "garbage-not-a-token" }) });
  check("(sanity) API rejects an unknown refresh token", reuse.status === 401);
  for (const p of [...pages, again]) await p.close();
}

// 7. logout revokes the refresh token at the API
{
  const rt = (await bob.ctx.cookies()).find(c => c.name === "nx_rt").value;
  await Promise.all([bob.page.waitForURL("**/login"), bob.page.click("text=Log out")]);
  check("logout clears the cookies", !(await bob.ctx.cookies()).some(c => ["nx_rt", "nx_at", "nx_sid"].includes(c.name)));
  const r = await fetch(API + "/auth/refresh", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ refreshToken: rt }) });
  check("the old refresh token is revoked at the API", r.status === 401, String(r.status));
  await bob.page.goto(WEB + "/projects");
  check("after logout, pages go to /login", bob.page.url().startsWith(WEB + "/login"));
}

// 7b. first use, in the browser only: account -> organization -> project -> member -> issue
{
  const DAVE = `dave-${run}@e2e.test`;
  const ctx = await browser.newContext(); const page = await ctx.newPage();
  const seenUrls = [];   // every URL any server is asked for: a link's token must never be in one
  page.on("request", r => seenUrls.push(r.url()));
  await page.goto(WEB + "/login");
  await page.click("text=Create an account");
  await page.waitForURL("**/register");
  await page.fill("input[name=displayName]", "Dave"); await page.fill("input[name=email]", DAVE);
  await page.fill("input[name=password]", "first-pass-1"); await page.fill("input[name=confirmation]", "different-1");
  await page.click("button:has-text('Create account')");
  await page.waitForSelector(".error[role=alert]");
  check("different passwords are refused and the e-mail is kept", (await page.inputValue("input[name=email]")) === DAVE
    && (await page.inputValue("input[name=password]")) === "");
  await page.fill("input[name=password]", "first-pass-1"); await page.fill("input[name=confirmation]", "first-pass-1");
  await Promise.all([page.waitForURL("**/login?notice=registered"), page.click("button:has-text('Create account')")]);
  check("registering goes to sign in, with a notice", (await page.textContent(".notice")).includes("Account created"));
  await page.fill("input[name=email]", DAVE); await page.fill("input[name=password]", "first-pass-1");
  await Promise.all([page.waitForURL("**/dashboard"), page.click("button:has-text('Sign in')")]);
  check("a new account is told to create an organization", (await page.textContent("main")).includes("You are not a member of any organization yet"));
  await Promise.all([page.waitForURL("**/organizations/new"), page.click("text=New organization")]);

  const orgForm = page.locator("form", { has: page.locator("input[name=slug]") });
  await orgForm.locator("input[name=name]").fill("Dave Inc"); await orgForm.locator("input[name=slug]").fill("e2e-" + run);
  await orgForm.locator("button").click();
  await page.waitForSelector(".error[role=alert]");
  check("a taken short name is explained and the form is kept", (await page.textContent(".error[role=alert]")).includes("already uses this short name")
    && (await orgForm.locator("input[name=name]").inputValue()) === "Dave Inc");
  await orgForm.locator("input[name=slug]").fill("dave-" + run);
  await Promise.all([page.waitForURL("**/projects?org=*"), orgForm.locator("button").click()]);
  await page.waitForSelector("h1:has-text('Dave Inc')");
  check("creating an organization opens it", (await page.textContent("main")).includes("No projects yet"));

  await page.click("main >> text=Members");
  await page.waitForURL("**/members");
  await page.fill("input[name=email]", "nobody-" + run + "@e2e.test");
  await page.click("button:has-text('Add member')");
  await page.waitForSelector(".error[role=alert]");
  check("adding someone without an account is explained", (await page.textContent(".error[role=alert]")).includes("must create one first"));
  await page.fill("input[name=email]", CAROL);
  await page.click("button:has-text('Add member')");
  await page.waitForSelector(`td:has-text("${CAROL}")`);
  check("an added member appears in the list", true);
  const members = page.url();

  await page.click(".crumbs >> text=Dave Inc");
  await page.waitForURL("**/projects?org=*");
  await Promise.all([page.waitForURL("**/projects/new"), page.click("text=New project")]);
  const projectForm = page.locator("form", { has: page.locator("input[name=key]") });
  await projectForm.locator("input[name=name]").fill("First project"); await projectForm.locator("input[name=key]").fill("ONE");
  await Promise.all([page.waitForURL(/\/projects\/[0-9a-f-]{36}$/), projectForm.locator("button").click()]);
  check("creating a project opens it", (await page.textContent("h1")).includes("ONE - First project"));
  await Promise.all([page.waitForURL("**/issues/new"), page.click("text=New issue")]);
  await page.fill("input[name=title]", "First issue");
  await Promise.all([page.waitForURL(/\/issues\/[0-9a-f-]{36}$/), page.click("text=Create issue")]);
  check("a first issue can be created", (await page.textContent("h1")).includes("First issue"));

  await page.selectOption("select[name=status]", "TODO");
  await page.click("button:text-is('Update')");
  await page.waitForSelector(".status-pill:has-text('To do')");
  check("the status can be changed without opening the editor", true);
  await page.selectOption("select[name=status]", "DONE");   // not allowed from To do
  await page.click("button:text-is('Update')");
  await page.waitForSelector(".error[role=alert]");
  check("the API still decides which status changes are allowed", (await page.textContent(".error[role=alert]")).includes("not allowed"));
  // a save whose second part is refused: the first part is kept and is not a conflict afterwards
  await page.reload();
  await page.selectOption("select[name=priority]", "HIGH");
  await page.selectOption("select[name=status]", "DONE");
  await page.click("button:text-is('Update')");
  await page.waitForSelector("text=Your other changes were saved");
  await page.selectOption("select[name=status]", "IN_PROGRESS");
  await page.click("button:text-is('Update')");
  await page.waitForSelector(".status-pill:has-text('In progress')");
  check("after a partly refused save, correcting it does not conflict with your own change",
    await page.locator(".conflict").count() === 0 && (await page.inputValue("select[name=priority]")) === "HIGH");
  await page.selectOption("select[name=assigneeId]", { label: "Dave" });
  await page.click("button:text-is('Update')");
  await page.waitForSelector("text=Version 4");
  await page.reload();
  const assigned = await page.locator("select[name=assigneeId] option:checked").textContent();
  await page.selectOption("select[name=assigneeId]", "");
  await page.click("button:text-is('Update')");
  await page.waitForSelector("text=Version 5");
  await page.reload();
  check("the assignee can be set and removed", assigned === "Dave"
    && (await page.locator("select[name=assigneeId] option:checked").textContent()) === "No one", assigned);
  await page.click(".picker summary"); await page.click("text=All labels");
  await page.waitForURL("**/labels");
  await page.fill("input[name=name]", "design");
  await page.click("button:has-text('Create label')");
  await page.waitForSelector(".label-list >> text=design");
  check("a project manager can create a label", true);
  await page.click("button:has-text('Create label')");   // it was cleared after the API confirmed it, so there is nothing to send
  await page.waitForTimeout(1_000);
  check("sending the same form again does not create a second label", await page.locator(".label-list li").count() === 1);

  const before = await page.evaluate(() => getComputedStyle(document.body).backgroundColor);
  await page.click("[aria-label='Switch between light and dark']");
  const after = await page.evaluate(() => getComputedStyle(document.body).backgroundColor);
  await page.reload();
  check("the chosen theme survives a reload", before !== after
    && (await page.evaluate(() => getComputedStyle(document.body).backgroundColor)) === after);

  const outsider = await alice.ctx.newPage();   // a real user of ANOTHER organization
  const refused = await outsider.goto(members);
  check("another organization's member list is not found", refused.status() === 404 && !(await outsider.content()).includes(DAVE), String(refused.status()));
  await outsider.close();

  const MAIL = process.env.NEXUS_E2E_MAILPIT;
  if (MAIL) {
    // The newest mail to Dave with this subject: its link, and the token in it.
    const link = async (subject, not) => {
      for (let i = 0; i < 40; i++) {
        const found = await (await fetch(`${MAIL}/api/v1/search?query=${encodeURIComponent(`to:${DAVE} subject:"${subject}"`)}`)).json();
        const id = found.messages?.[0]?.ID;
        if (id) {
          const url = (await (await fetch(`${MAIL}/api/v1/message/${id}`)).json()).Text.match(/https?:\S+token=[A-Za-z0-9_-]{43}/)?.[0];
          if (url && url !== not) return url;
        }
        await new Promise(r => setTimeout(r, 250));
      }
      throw new Error("no mail: " + subject);
    };
    const here = (url) => { const u = new URL(url); return WEB + u.pathname + u.search + u.hash; };   // same link, this web app
    const tokens = [];
    const tokenOf = (url) => { const t = url.split("token=")[1]; tokens.push(t); return t; };

    const firstLink = await link("Confirm your e-mail address");
    tokenOf(firstLink);
    check("the mail's link keeps the token in the fragment", firstLink.includes("/verify-email#token="), firstLink.split("token=")[0]);
    await page.goto(WEB + "/account");
    await page.click("button:has-text('Send a new confirmation link')");
    await page.waitForSelector("text=Check your inbox");
    // At most one mail a minute (ADR-023): nothing new yet, and the page must not claim otherwise.
    await new Promise(r => setTimeout(r, 2_000));
    check("no second mail within a minute, and the page says so", (await link("Confirm your e-mail address")) === firstLink
      && (await page.textContent(".notice")).includes("less than a minute ago"));
    await new Promise(r => setTimeout(r, 60_000));
    await page.click("button:has-text('Send a new confirmation link')");
    const newLink = await link("Confirm your e-mail address", firstLink);
    tokenOf(newLink);

    const fresh = await browser.newContext(); const mailPage = await fresh.newPage();   // no session, as from a mail app
    mailPage.on("request", r => seenUrls.push(r.url()));
    await mailPage.goto(here(firstLink));
    await mailPage.waitForFunction(() => location.hash === "");
    await mailPage.click("button:has-text('Confirm my e-mail')");
    await mailPage.waitForSelector(".error[role=alert]");
    check("the older link no longer works", (await mailPage.textContent(".error[role=alert]")).includes("invalid or has expired"));
    await mailPage.goto(here(newLink));   // same tab, only the fragment changes: no page load
    await mailPage.waitForFunction(() => location.hash === "");
    await page.reload();
    check("opening a link does not use it up: a click is required", (await page.textContent("main")).includes("not confirmed yet"));
    await mailPage.click("button:has-text('Confirm my e-mail')");
    await mailPage.waitForSelector("text=Your e-mail is confirmed");
    check("the token leaves the address bar and stays out", !mailPage.url().includes("token") && mailPage.url() === WEB + "/verify-email", mailPage.url().split("#")[0]);
    await page.reload();
    check("the account page shows the e-mail as confirmed", (await page.textContent("main")).includes("Your e-mail is confirmed"));

    await mailPage.goto(WEB + "/forgot-password");
    await mailPage.fill("input[name=email]", "nobody-" + run + "@e2e.test");
    await mailPage.click("button:has-text('Send the link')");
    const unknown = await mailPage.textContent(".notice");
    await mailPage.goto(WEB + "/forgot-password");
    await mailPage.fill("input[name=email]", DAVE);
    await mailPage.click("button:has-text('Send the link')");
    check("a forgotten password gets the same answer with or without an account", (await mailPage.textContent(".notice")) === unknown);
    const resetLink = await link("Reset your password");
    tokenOf(resetLink);
    const daveRefresh = (await ctx.cookies()).find(c => c.name === "nx_rt").value;
    await page.goto(here(resetLink));   // in the signed-in browser
    await page.waitForFunction(() => location.hash === "");
    await page.fill("input[name=password]", "\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}");
    await page.fill("input[name=confirmation]", "\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}\u{1F511}");
    await page.click("button:has-text('Save the new password')");
    await page.waitForSelector(".error[role=alert]");
    check("a refused password is explained", (await page.textContent(".error[role=alert]")).includes("not allowed"));
    await page.fill("input[name=password]", "second-pass-2"); await page.fill("input[name=confirmation]", "second-pass-2");
    await Promise.all([page.waitForURL("**/login?notice=password-reset"), page.click("button:has-text('Save the new password')")]);
    check("the link survives a refused password, and the reset ends this browser's session",
      !(await ctx.cookies()).some(c => ["nx_at", "nx_rt", "nx_sid"].includes(c.name)));
    const old = await fetch(API + "/auth/refresh", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ refreshToken: daveRefresh }) });
    check("the reset revoked the old session at the API", old.status === 401, String(old.status));
    await page.fill("input[name=email]", DAVE); await page.fill("input[name=password]", "second-pass-2");
    await Promise.all([page.waitForURL("**/dashboard"), page.click("button:has-text('Sign in')")]);
    check("the new password signs in", true);
    check("no request URL ever carried a link's token", tokens.length === 3 && !seenUrls.some(u => tokens.some(t => u.includes(t))), seenUrls.length + " requests");
    await fresh.close();
  }
  await ctx.close();
}

// 7c. the dashboard: totals cover only what each person can see (ADR-069)
{
  const token = async (email) => (await api("/auth/login", { email, password: "s3cret1234" })).accessToken;
  const aliceToken = await token(ALICE);
  const bobAgain = await signIn(BOB);   // MEMBER of alice's organization
  const open = async (page) => {
    await page.goto(WEB + "/dashboard?org=" + org.id);
    await page.waitForSelector("h1:has-text('Acme')");
    const tiles = await page.locator(".tile dd").allTextContents();
    return { issues: Number(tiles[0]), assigned: Number(tiles[1]), incidents: Number(tiles[2]), text: await page.textContent("main") };
  };
  const bobBefore = await open(bobAgain.page), aliceBefore = await open(alice.page);
  const secret = (await api("/projects", { organizationId: org.id, name: "Secret plans", key: "SEC", visibility: "PRIVATE" }, aliceToken)).id;
  await api("/issues", { projectId: secret, title: "Hidden issue " + run }, aliceToken);
  await api(`/projects/${secret}/incidents`, { title: "Hidden incident " + run }, aliceToken);
  await api(`/projects/${PRJ}/incidents`, { title: "Checkout is down" }, aliceToken);
  const env = (await api(`/projects/${PRJ}/environments`, { name: "staging", tier: "STAGING" }, aliceToken)).id;
  await api(`/projects/${PRJ}/environments/${env}/deployments`, { release: "1.4.2" }, aliceToken);
  const bobAfter = await open(bobAgain.page), aliceAfter = await open(alice.page);
  check("the owner's dashboard includes the private project", aliceAfter.issues === aliceBefore.issues + 1
    && aliceAfter.incidents === aliceBefore.incidents + 2 && aliceAfter.text.includes("Hidden issue") && aliceAfter.text.includes("Hidden incident"),
    JSON.stringify([aliceBefore.issues, aliceAfter.issues]));
  check("a member's totals and lists do not include it", bobAfter.issues === bobBefore.issues
    && bobAfter.incidents === bobBefore.incidents + 1 && !/Hidden|Secret plans/.test(bobAfter.text), JSON.stringify([bobBefore.issues, bobAfter.issues]));
  check("visible incidents and deployments are listed", bobAfter.text.includes("Checkout is down") && bobAfter.text.includes("1.4.2 to staging"));
  const bars = (await bobAgain.page.locator(".bar-value").allTextContents()).map(Number);
  check("the status bars add up to the open total", bars.length === 6 && bars.slice(0, 4).reduce((a, b) => a + b) === bobAfter.issues, JSON.stringify(bars));
  await bobAgain.page.goto(WEB + "/dashboard?org=00000000-0000-4000-8000-000000000000");
  check("an organization that is not yours is never shown", (await bobAgain.page.textContent("h1")).includes("Acme"));
  await bobAgain.page.goto(WEB + "/");
  check("the start page is the dashboard", bobAgain.page.url() === WEB + "/dashboard");
  await bobAgain.ctx.close();
}

// 7d. notifications
{
  const send = async (method, path, token, body) => {
    const r = await fetch(API + path, { method, headers: { "Content-Type": "application/json", Authorization: "Bearer " + token }, body: body && JSON.stringify(body) });
    if (!r.ok) throw new Error(`${method} ${path} -> ${r.status}`);
    const text = await r.text();   // some answers have no body
    return text ? JSON.parse(text) : null;
  };
  const bobAgain = await signIn(BOB);
  const page = bobAgain.page;
  const tokenOf = async (who) => (await who.ctx.cookies()).find(c => c.name === "nx_at").value;
  await alice.page.goto(WEB + "/dashboard");   // renews alice's session if it is about to expire
  const aliceToken = await tokenOf(alice), bobId = (await send("GET", "/me", await tokenOf(bobAgain))).userId;
  await send("POST", "/me/notifications/read-all", await tokenOf(bobAgain));   // whatever earlier steps left
  await page.goto(WEB + "/account");
  await page.waitForResponse(r => r.url() === WEB + "/notifications/count");
  check("no unread notifications, no badge", await page.locator(".bell-count").count() === 0);
  const aliceBefore = (await send("GET", "/me/notifications/unread-count", aliceToken)).unread;

  const secret = (await api("/projects", { organizationId: org.id, name: "Bell", key: "BELL", visibility: "PRIVATE" }, aliceToken)).id;
  await send("POST", `/projects/${secret}/members`, aliceToken, { email: BOB });
  const assign = async (projectId, title) => {
    const issue = await api("/issues", { projectId, title }, aliceToken);
    await send("PUT", `/issues/${issue.id}/assignee`, aliceToken, { assigneeId: bobId, expectedVersion: 0 });
    return issue.id;
  };
  const shared = await assign(PRJ, "Shared work " + run);
  await assign(secret, "Private work " + run);   // bob is a member: one for the issue, one for the assignment
  const unreadIs = async (wanted) => {
    for (let i = 0; i < 40; i++) {
      if ((await send("GET", "/me/notifications/unread-count", await tokenOf(bobAgain))).unread === wanted) return true;
      await new Promise(r => setTimeout(r, 250));
    }
    return false;
  };
  check("(setup) the notifications were delivered", await unreadIs(3));
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));   // as when coming back to the tab
  await page.waitForSelector(".bell-count:text-is('3')");
  check("the badge shows the unread count without a reload", (await page.getAttribute(".bell", "aria-label")) === "Notifications, 3 unread");
  check("whoever made the change is not notified", (await send("GET", "/me/notifications/unread-count", aliceToken)).unread === aliceBefore);

  await page.click(".bell");
  await page.waitForSelector(".notification");
  let text = await page.textContent("main");
  check("each notification says what happened and where", text.includes("Shared work") && text.includes("You were assigned to this issue")
    && text.includes("New issue in a project you are a member of"));
  await send("DELETE", `/projects/${secret}/members/${bobId}`, aliceToken);
  await page.reload();
  await page.waitForSelector(".bell-count:text-is('1')");
  text = await page.textContent("main");
  check("losing access to a project hides its notifications and lowers the count", !/Private work|BELL-/.test(text) && text.includes("Shared work"));

  await Promise.all([page.waitForURL("**/issues/" + shared), page.click(`.link-button:has-text("Shared work ${run}")`)]);
  await page.waitForSelector(".bell-count", { state: "detached" });
  check("opening a notification opens its issue and marks it as read", (await page.textContent("h1")).includes("Shared work"));
  await page.goto(WEB + "/notifications?view=unread");
  check("the Unread tab leaves it out", (await page.textContent("main")).includes("You are all caught up"));

  await assign(PRJ, "Second " + run); await assign(PRJ, "Third " + run);
  check("(setup) two more were delivered", await unreadIs(2));
  await page.reload();
  await page.waitForSelector(".bell-count:text-is('2')");
  await page.click(".notification >> nth=0 >> text=Mark as read");
  await page.waitForSelector(".bell-count:text-is('1')");
  await page.waitForFunction(() => document.querySelectorAll(".notification").length === 1);   // the bell can be faster
  check("marking one as read updates the list and the badge", true);
  await page.click("text=Mark all as read");
  await page.waitForSelector(".bell-count", { state: "detached" });
  await page.waitForSelector("text=You are all caught up");
  check("marking all as read empties the Unread tab and removes the badge", true);

  // the background count never renews a session
  const before = (await bobAgain.ctx.cookies()).find(c => c.name === "nx_rt").value;
  const expired = "e30." + Buffer.from(JSON.stringify({ exp: 1 })).toString("base64url") + ".sig";
  await bobAgain.ctx.addCookies([{ name: "nx_at", value: expired, url: WEB, httpOnly: true, sameSite: "Strict" }]);
  const answer = await bobAgain.ctx.request.get(WEB + "/notifications/count", { maxRedirects: 0 });
  const kept = await bobAgain.ctx.cookies();
  check("with an expired token, the count answers 401 and does not renew the session", answer.status() === 401
    && !answer.headers()["set-cookie"] && kept.find(c => c.name === "nx_rt").value === before && kept.find(c => c.name === "nx_at").value === expired,
    String(answer.status()));
  await page.goto(WEB + "/notifications");
  check("opening a page still renews it", (await page.textContent("h1")) === "Notifications"
    && (await bobAgain.ctx.cookies()).find(c => c.name === "nx_rt").value !== before);
  const nobody = await browser.newContext();
  const refused = await nobody.request.get(WEB + "/notifications/count", { maxRedirects: 0 });
  check("the count needs a session", refused.status() === 401 && (await refused.text()) === "");
  await nobody.close();
  await bobAgain.ctx.close();
}

// 7e. management: settings, members, labels, trash, account
{
  const send = async (method, path, token, body) => {
    const r = await fetch(API + path, { method, headers: { "Content-Type": "application/json", Authorization: "Bearer " + token }, body: body && JSON.stringify(body) });
    const text = await r.text();
    if (!r.ok) throw new Error(`${method} ${path} -> ${r.status} ${text}`);
    return text ? JSON.parse(text) : null;
  };
  const page = alice.page;
  await page.goto(WEB + "/dashboard?org=" + org.id);   // renews alice's session if needed
  const aliceToken = (await alice.ctx.cookies()).find(c => c.name === "nx_at").value;
  const bobAgain = await signIn(BOB);
  const managed = (await api("/projects", { organizationId: org.id, name: "Managed", key: "MGD", visibility: "ORGANIZATION" }, aliceToken)).id;
  const issue = (await api("/issues", { projectId: managed, title: "To the trash " + run }, aliceToken)).id;
  const home = WEB + "/projects/" + managed;

  await page.fill("input[name=key]", "mgd-1");
  await Promise.all([page.waitForURL("**/issues/" + issue), page.click(".find button")]);
  check("an issue opens by its key", (await page.textContent("h1")).includes("To the trash"));
  for (const bad of ["MGD-999", "nonsense", "../../projects"]) {
    await page.goto(WEB + `/organizations/${org.id}/find?key=` + encodeURIComponent(bad));
    if (!(await page.textContent("main")).includes("Issue not found")) check("a bad key is not found: " + bad, false);
  }

  // a plain member sees the settings, but the API refuses the changes
  await bobAgain.page.goto(home + "/settings");
  await bobAgain.page.click("button:has-text('Archive project')");
  await bobAgain.page.click(".danger-zone button:text-is('Yes')");
  await bobAgain.page.waitForSelector("text=You do not have permission");
  check("a member cannot archive a project", (await send("GET", "/projects/" + managed, aliceToken)).archived === false);
  await bobAgain.page.goto(home + "/trash");
  check("a member cannot see the trash", (await bobAgain.page.textContent("main")).includes("Only people who manage"));
  await bobAgain.page.goto(WEB + "/issues/" + issue);
  check("a member is not offered the trash", await bobAgain.page.locator("text=Move to the trash").count() === 0);

  // visibility and project members
  await page.goto(home + "/settings");
  await page.selectOption("select[name=visibility]", "PRIVATE");
  await page.click("button:text-is('Change visibility')");
  check("changing the visibility asks first", (await send("GET", "/projects/" + managed, aliceToken)).visibility === "ORGANIZATION");
  await page.click("button:text-is('Yes')");
  await page.waitForSelector(".page-head .badge:has-text('Private')");
  const hidden = await bobAgain.page.goto(home);
  check("a private project disappears for other members", hidden.status() === 404);
  await page.fill("input[name=email]", BOB);
  await page.click("button:text-is('Add to the project')");
  await page.waitForSelector(`.plain-list >> text=${BOB}`);
  check("an added project member can open it", (await bobAgain.page.goto(home)).status() === 200);
  const bobRow = page.locator(".plain-list .row", { hasText: BOB });   // alice, who created it, is a member too
  await bobRow.locator("button:text-is('Remove')").click();
  await bobRow.locator("button:text-is('Yes')").click();
  await bobRow.waitFor({ state: "detached" });
  check("a removed project member cannot", (await bobAgain.page.goto(home)).status() === 404);

  // labels
  await api(`/projects/${managed}/labels`, { name: "old name", color: "#112233" }, aliceToken);
  await page.goto(home + "/labels");
  await page.click(".row-edit summary");
  await page.fill(".row-edit input[name=name]", "new name");
  await page.click(".row-edit button:text-is('Save')");
  await page.waitForSelector(".label-list .label-chip:has-text('new name')");
  check("a label can be renamed", true);
  await page.click(".row-edit button:text-is('Delete')");
  await page.click(".row-edit button:text-is('Yes')");
  await page.waitForSelector("text=No labels yet");
  check("a label can be deleted, after asking", true);

  // trash: a stale page never trashes a changed issue
  await page.goto(WEB + "/issues/" + issue);
  await send("PATCH", "/issues/" + issue, aliceToken, { title: "Changed first " + run, expectedVersion: 0 });
  await page.waitForSelector("text=has changed since you opened it", { timeout: 10_000 });
  await page.click("button:text-is('Move to the trash')");
  await page.click(".issue-side button:text-is('Yes')");
  await page.waitForSelector("text=Someone else changed this in the meantime");
  check("an issue that just changed is not trashed", (await send("GET", "/issues/" + issue, aliceToken)).version === 1);
  await page.reload();
  await page.click("button:text-is('Move to the trash')");
  await Promise.all([page.waitForURL("**/projects/" + managed), page.click(".issue-side button:text-is('Yes')")]);
  check("a trashed issue is gone", (await page.goto(WEB + "/issues/" + issue)).status() === 404);
  await page.goto(home + "/trash");
  await page.click("button:text-is('Restore')");
  await page.waitForSelector("text=The trash is empty");
  check("and can be restored", (await page.goto(WEB + "/issues/" + issue)).status() === 200);

  // archive and restore
  await page.goto(home + "/settings");
  await page.click("button:has-text('Archive project')");
  await page.click(".danger-zone button:text-is('Yes')");
  await page.waitForSelector("text=Archived: read-only");
  await page.goto(home);
  check("an archived project offers no new issue", await page.locator("a:has-text('New issue')").count() === 0);
  await page.goto(home + "/settings");
  await page.click("button:has-text('Restore project')");
  await page.click(".danger-zone button:text-is('Yes')");
  await page.waitForSelector("button:has-text('Archive project')");
  check("and can be restored too", (await send("GET", "/projects/" + managed, aliceToken)).archived === false);

  // roles: what the page does must use the CURRENT state, even for the same choice twice
  await page.goto(WEB + `/organizations/${org.id}/members`);
  const bobId = (await send("GET", `/organizations/${org.id}/members`, aliceToken)).items.find(m => m.email === BOB).userId;
  const roleOfBob = async () => (await send("GET", `/organizations/${org.id}/members`, aliceToken)).items.find(m => m.email === BOB).role;
  const row = page.locator(`tr:has-text("${BOB}")`);
  const makeAdmin = async () => {
    await row.locator("select").selectOption("ADMIN");
    await row.locator("button:text-is('Change')").click();
    await row.locator("button:text-is('Yes')").click();
    await row.locator("button:text-is('Change')").waitFor();
  };
  await makeAdmin();
  check("a role can be changed", await roleOfBob() === "ADMIN");
  await send("PATCH", `/organizations/${org.id}/members/${bobId}`, aliceToken, { role: "MEMBER" });   // someone else, meanwhile
  await makeAdmin();   // the page still shows ADMIN: exactly the same request again
  check("the same change again really runs (no old answer is replayed)", await roleOfBob() === "ADMIN");
  await send("PATCH", `/organizations/${org.id}/members/${bobId}`, aliceToken, { role: "MEMBER" });
  const mine = page.locator(`tr:has-text("${ALICE}")`);
  await mine.locator("button:text-is('Leave')").click();
  await mine.locator("button:text-is('Yes')").click();
  await mine.locator("text=needs at least one owner").waitFor();
  check("the last owner cannot leave", (await send("GET", "/organizations/" + org.id, aliceToken)).id === org.id);
  await bobAgain.ctx.close();

  // account: an account of its own, so nothing else is signed out
  const ERIN = `erin-${run}@e2e.test`;
  await api("/auth/register", { email: ERIN, password: "s3cret1234", displayName: "Erin" });
  const erin = await signIn(ERIN);
  const account = erin.page.locator("section.card", { has: erin.page.locator("input[name=newPassword]") });
  const fillPassword = async (current, next, again) => {
    await account.locator("input[name=currentPassword]").fill(current);
    await account.locator("input[name=newPassword]").fill(next);
    await account.locator("input[name=confirmation]").fill(again);
    await account.locator("button").click();
  };
  await erin.page.goto(WEB + "/account");
  await fillPassword("not-it-12345", "new-secret-1", "new-secret-1");
  await erin.page.waitForSelector("text=The current password is wrong");
  check("a wrong current password is explained, and no password stays in the form",
    (await account.locator("input[name=newPassword]").inputValue()) === "");
  const oldRefresh = (await erin.ctx.cookies()).find(c => c.name === "nx_rt").value;
  await fillPassword("s3cret1234", "new-secret-1", "new-secret-1");
  await erin.page.waitForURL("**/login?notice=password-reset");
  const reused = await fetch(API + "/auth/refresh", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ refreshToken: oldRefresh }) });
  check("changing the password ends every session, here and at the API", reused.status === 401
    && !(await erin.ctx.cookies()).some(c => ["nx_at", "nx_rt", "nx_sid"].includes(c.name)));
  await erin.page.fill("input[name=email]", ERIN); await erin.page.fill("input[name=password]", "new-secret-1");
  await Promise.all([erin.page.waitForURL("**/dashboard"), erin.page.click("button:has-text('Sign in')")]);
  await erin.page.goto(WEB + "/account");
  const zone = erin.page.locator(".danger-zone");
  await zone.locator("input").fill("new-secret-1");
  await zone.locator("button:has-text('Deactivate my account')").click();
  check("deactivating asks first", await zone.locator("button:text-is('Yes')").count() === 1);
  await zone.locator("button:text-is('Yes')").click();
  await erin.page.waitForURL("**/login?notice=deactivated");
  const gone = await fetch(API + "/auth/login", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ email: ERIN, password: "new-secret-1" }) });
  check("a deactivated account cannot sign in", gone.status === 401);
  await erin.ctx.close();
}

// 7f. operations: environments, deployments, automations, incidents, alert rules
{
  const page = alice.page;
  await page.goto(WEB + "/dashboard?org=" + org.id);   // renews alice's session if needed
  const aliceToken = (await alice.ctx.cookies()).find(c => c.name === "nx_at").value;
  const get = async (path) => (await fetch(API + path, { headers: { Authorization: "Bearer " + aliceToken } })).json();
  const ops = (await api("/projects", { organizationId: org.id, name: "Operations", key: "OPS", visibility: "ORGANIZATION" }, aliceToken)).id;
  const home = WEB + "/projects/" + ops;
  const form = (button) => page.locator("form", { has: page.locator(`button:text-is("${button}")`) });

  // environments
  await page.goto(home + "/environments");
  const create = form("Create environment");
  for (const [name, tier] of [["staging", "STAGING"], ["production", "PRODUCTION"]]) {
    await create.locator("input[name=name]").fill(name); await create.locator("select").selectOption(tier);
    await create.locator("button").click();
    await page.waitForSelector(`.row-title:text-is("${name}")`);
    check(`the form is cleared after creating ${name}`, (await create.locator("input[name=name]").inputValue()) === "");
  }
  await create.locator("input[name=name]").fill("staging");
  await create.locator("button").click();
  await page.waitForSelector("text=already has an environment with that name");
  check("a repeated environment name is explained and kept", (await create.locator("input[name=name]").inputValue()) === "staging");
  const environments = await get(`/projects/${ops}/environments`);
  const idOf = (name) => environments.find(e => e.name === name).id;
  const staging = page.locator(".row", { has: page.locator('.row-title:text-is("staging")') });
  await staging.locator("summary").click();
  await fetch(`${API}/projects/${ops}/environments/${idOf("staging")}`, { method: "PATCH", headers: { "Content-Type": "application/json", Authorization: "Bearer " + aliceToken }, body: JSON.stringify({ name: "staging-2", expectedVersion: 0 }) });
  await staging.locator("input[name=name]").fill("mine");
  await staging.locator("button:text-is('Save')").click();
  await page.waitForSelector("text=Someone else changed this in the meantime");
  check("an environment changed by someone else is not overwritten", (await get(`/projects/${ops}/environments/${idOf("staging")}`)).name === "staging-2");

  // automations, created from the page
  await page.goto(home + "/automation");
  await page.click("summary:has-text('open an incident after a deployment')");
  const afterDeploy = page.locator("details", { hasText: "open an incident after a deployment" });
  await afterDeploy.locator("input[name=name]").fill("Failed deployment");
  await afterDeploy.locator("button").click();
  await page.waitForSelector("text=ends as failed, rollback failed, rolled back, open a SEV2 incident");
  await page.click("summary:has-text('add a note to new incidents')");
  const addNote = page.locator("details", { hasText: "add a note to new incidents" });
  await addNote.locator("input[name=name]").fill("Who to call");
  await addNote.locator("textarea").fill("Call <b>the on-call person</b>");
  await addNote.locator("button").click();
  await page.waitForSelector('text=When an incident opens, add a note: "Call <b>the on-call person</b>"');
  check("both kinds of automation can be created, and are explained", true);

  // a deployment that works, then one that fails and starts the chain
  await page.goto(home + "/environments/" + idOf("staging"));
  await page.fill("input[name=release]", "1.0.0");
  await Promise.all([page.waitForURL("**/deployments/**"), page.click("button:has-text('Deploy (simulated)')")]);
  await page.waitForSelector(".sub-head .badge:text-is('Succeeded')", { timeout: 30_000 });
  check("a deployment page follows the deployment to its end", (await page.textContent(".timeline")).includes("Succeeded")
    && await page.locator("text=Cancel deployment").count() === 0);
  const first = page.url();
  await page.goto(home + "/environments/" + idOf("staging"));
  await page.fill("input[name=release]", "1.0.0");
  await Promise.all([page.waitForURL("**/deployments/**"), page.click("button:has-text('Deploy (simulated)')")]);
  check("the same release can be deployed again", page.url() !== first);
  await page.waitForSelector(".sub-head .badge:text-is('Succeeded')", { timeout: 30_000 });
  await page.goto(home + "/environments/" + idOf("staging"));
  await page.fill("input[name=release]", "1.0.1+fail-deploy");
  await Promise.all([page.waitForURL("**/deployments/**"), page.click("button:has-text('Deploy (simulated)')")]);
  await page.waitForSelector("text=It failed at: Deploy", { timeout: 30_000 });
  let incident;
  for (let i = 0; i < 60 && !incident; i++) {
    incident = (await get(`/projects/${ops}/incidents?unresolvedOnly=true`)).items[0];
    if (!incident) await new Promise(r => setTimeout(r, 500));
  }
  await page.goto(home + "/incidents");
  await Promise.all([page.waitForURL("**/incidents/" + incident.id), page.click(".row-title")]);
  for (let i = 0; i < 20 && !(await page.textContent(".timeline")).includes("on-call"); i++) { await page.waitForTimeout(500); await page.reload(); }
  check("a failed deployment opens an incident, and a second automation adds its note as plain text",
    (await page.textContent(".timeline")).includes("Call <b>the on-call person</b>") && await page.locator(".timeline b").count() === 0);
  await page.goto(home + "/automation");
  await Promise.all([page.waitForURL(/automation\/[0-9a-f-]{36}$/), page.click(".row-title:has-text('Failed deployment')")]);
  check("the automation's run links to its incident", (await page.getAttribute("a:has-text('Open the incident')", "href")).endsWith(incident.id));

  // the incident: only the API's transitions, versions, and notes
  await page.goto(home + "/incidents/" + incident.id);
  const offered = async () => (await page.locator(".transitions button").allTextContents()).sort().join();
  check("only the allowed status changes are offered", await offered() === "Mark as acknowledged,Mark as resolved", await offered());
  const stale = await alice.ctx.newPage();
  await stale.goto(page.url());
  await page.click("button:text-is('Mark as acknowledged')");
  await page.waitForSelector(".sub-head .badge:text-is('Acknowledged')");
  await stale.click("button:text-is('Mark as acknowledged')");
  await stale.waitForSelector("text=Someone else changed this in the meantime");
  check("a stale page cannot change the status", (await get(`/projects/${ops}/incidents/${incident.id}`)).version === 1);
  await stale.close();
  for (let i = 1; i <= 2; i++) {
    await page.fill("textarea[name=text]", "Same note " + run);
    await page.click("button:text-is('Add note')");
    await page.waitForFunction((n) => [...document.querySelectorAll(".timeline-note")].filter(e => e.textContent.startsWith("Same note")).length === n, i);
  }
  check("the same note can be added twice on purpose", true);
  await page.click("button:text-is('Mark as resolved')");
  check("resolving asks first", (await get(`/projects/${ops}/incidents/${incident.id}`)).status === "ACKNOWLEDGED");
  await page.click(".transitions button:text-is('Yes')");
  await page.waitForSelector(".sub-head .badge:text-is('Resolved')");
  check("a resolved incident offers nothing more", await page.locator(".transitions").count() === 0);

  // alert rule -> incident, then disabled for good
  await page.goto(home + "/automation");
  await page.click("summary:has-text('New alert rule')");
  const rule = form("Create alert rule");
  await rule.locator("input[name=metric]").fill("error_rate"); await rule.locator("input[name=threshold]").fill("2.5");
  await rule.locator("button").click();
  await page.waitForSelector("text=error_rate > 2.5");
  await api(`/projects/${ops}/metric-samples`, { metric: "error_rate", value: 9 }, aliceToken);
  await page.goto(home + "/incidents");
  await page.waitForSelector(".row-title:has-text('error_rate')");
  check("a metric above an alert rule's limit opens an incident", true);
  await page.goto(home + "/automation");
  const ruleRow = page.locator(".row", { hasText: "error_rate" });
  await ruleRow.locator("button:text-is('Disable')").click();
  await ruleRow.locator("button:text-is('Yes')").click();
  await ruleRow.locator(".badge:text-is('Disabled')").waitFor();
  check("an alert rule can be disabled, after asking", (await get(`/projects/${ops}/alert-rules`))[0].enabled === false);

  // a plain member: may deploy to staging, not to production
  const bobAgain = await signIn(BOB);
  await bobAgain.page.goto(home + "/environments/" + idOf("production"));
  await bobAgain.page.fill("input[name=release]", "2.0.0");
  await bobAgain.page.click("button:has-text('Deploy (simulated)')");
  await bobAgain.page.waitForSelector("text=You do not have permission");
  check("a member cannot deploy to production", (await get(`/projects/${ops}/environments/${idOf("production")}/deployments`)).items.length === 0);
  await bobAgain.ctx.close();

  // another organization sees none of it
  const carolAgain = await signIn(CAROL);
  const paths = ["/environments", "/environments/" + idOf("staging"), "/incidents", "/incidents/new", "/incidents/" + incident.id, "/automation",
    "/settings", "/trash", "/labels", first.slice(home.length)];
  const answers = [];
  for (const path of paths) answers.push((await carolAgain.page.goto(home + path)).status());
  check("every project page is 404 for another organization", answers.every(status => status === 404), JSON.stringify(answers));
  await carolAgain.ctx.close();
}

// 7g. teams, audit log, assistant
{
  const page = alice.page;
  await page.goto(WEB + "/dashboard?org=" + org.id);
  const token = async () => (await alice.ctx.cookies()).find(c => c.name === "nx_at").value;
  const get = async (path) => (await fetch(API + path, { headers: { Authorization: "Bearer " + await token() } })).json();
  const home = WEB + "/organizations/" + org.id;

  await page.goto(home + "/teams");
  await page.fill("input[name=name]", "Platform"); await page.fill("input[name=slug]", "platform");
  await Promise.all([page.waitForURL(/teams\/[0-9a-f-]{36}$/), page.click("button:text-is('Create team')")]);
  const teamId = page.url().split("/").pop();
  check("a new team opens", (await page.textContent("h1")).includes("Platform"));
  const bobOption = page.locator("select[name=userId] option", { hasText: BOB });
  await page.selectOption("select[name=userId]", await bobOption.getAttribute("value"));
  await page.click("button:text-is('Add to the team')");
  await page.waitForSelector(`.plain-list >> text=${BOB}`);
  check("a person can be added, and is not offered again", await bobOption.count() === 0);
  await page.locator("section.card", { hasText: "Details" }).locator("input[name=description]").fill("Runs <i>everything</i>");
  await page.click("button:text-is('Save')");
  await page.waitForSelector("p.muted:text-is('Runs <i>everything</i>')");
  check("a team can be edited, and its text is plain text", (await get(`/organizations/${org.id}/teams/${teamId}`)).version >= 1);
  await page.click(".plain-list button:text-is('Remove')");
  await page.click(".plain-list button:text-is('Yes')");
  await page.waitForSelector("text=No one yet");
  await page.click("button:text-is('Archive team')");
  await page.click(".danger-zone button:text-is('Yes')");
  await page.waitForSelector("button:text-is('Restore team')");
  check("a person can be removed and the team archived", (await get(`/organizations/${org.id}/teams/${teamId}`)).archived === true);

  await page.goto(home + "/audit");
  await page.waitForSelector(".audit-list");
  const before = await page.locator(".audit-list .row").count();
  const name = await page.locator(".audit-list .row-link").first().textContent();
  await page.locator(".audit-list .row-link").first().click();
  await page.waitForSelector("text=Clear the filters");
  const names = await page.locator(".audit-list .row-link").allTextContents();
  check("the audit log lists actions and filters by one", before > 5 && names.length > 0 && names.every(n => n === name), name);
  // The page shows people's names, and in this test a name IS an e-mail: so check the log itself.
  const log = [];
  for (let next = ""; next !== null && log.length < 1_000;) {
    const part = await get(`/organizations/${org.id}/audit-events?limit=100${next && "&cursor=" + encodeURIComponent(next)}`);
    log.push(...part.items);
    next = part.nextCursor ?? null;
  }
  check("the audit log holds no e-mail", log.length > 20 && !JSON.stringify(log).includes("@"), log.length + " entries");
  const bobAgain = await signIn(BOB);
  await bobAgain.page.goto(home + "/audit");
  check("a plain member cannot see the audit log", (await bobAgain.page.textContent("main")).includes("Only owners and admins")
    && await bobAgain.page.locator(".audit-list").count() === 0);
  await bobAgain.ctx.close();
  const carolAgain = await signIn(CAROL);
  const answers = [];
  for (const path of ["/members", "/teams", "/teams/" + teamId, "/audit", "/projects/new"]) answers.push((await carolAgain.page.goto(home + path)).status());
  answers.push((await carolAgain.page.goto(WEB + `/projects/${PRJ}/assistant`)).status());
  check("every organization page is 404 for another organization", answers.every(s => s === 404), JSON.stringify(answers));
  await carolAgain.ctx.close();

  // assistant: off by default in this environment
  await page.goto(WEB + `/projects/${PRJ}/assistant`);
  await page.fill("textarea[name=question]", "What is open?");
  await page.click("button:text-is('Ask')");
  await page.waitForSelector("text=The assistant is turned off");
  check("a turned-off assistant says so and keeps the question", (await page.inputValue("textarea[name=question]")) === "What is open?");
  // a hostile answer is text: nothing runs, links or loads
  const outside = [];
  page.on("request", r => { if (!r.url().startsWith(WEB)) outside.push(r.url()); });
  const hostile = '<img src="https://evil.test/a.png" onerror="window.__pwned=1"><script>window.__pwned=1</script> ![x](https://evil.test/b.png) [click](https://evil.test)';
  await page.route("**/assistant/ask", r => r.fulfill({ json: { answer: hostile, outcome: "ANSWERED", tools: ["search_issues"] } }));
  await page.click("button:text-is('Ask')");
  await page.waitForSelector(".answer");
  await page.waitForTimeout(1_000);
  check("a hostile answer is shown as plain text and loads nothing", (await page.textContent(".answer")) === hostile
    && await page.locator(".answer *").count() === 0 && outside.length === 0 && !(await page.evaluate(() => window.__pwned)), JSON.stringify(outside));
  await page.unroute("**/assistant/ask");
  // a slow answer can be abandoned
  await page.route("**/assistant/ask", () => {});
  await page.fill("textarea[name=question]", "Slow one");
  await page.click("button:text-is('Ask')");
  await page.click("button:text-is('Stop waiting')");
  await page.waitForSelector("text=You stopped waiting");
  check("a slow answer can be abandoned", (await page.inputValue("textarea[name=question]")) === "Slow one");
  await page.unroute("**/assistant/ask");
  // other sites: the cookies are there, the Origin is not ours
  const ask = (headers, data) => alice.ctx.request.post(WEB + `/projects/${PRJ}/assistant/ask`, { headers, data, maxRedirects: 0 });
  const codes = [
    (await ask({ "Content-Type": "application/json", Origin: "https://evil.test" }, '{"question":"x"}')).status(),
    (await ask({ "Content-Type": "application/json" }, '{"question":"x"}')).status(),
    (await ask({ "Content-Type": "text/plain", Origin: WEB }, '{"question":"x"}')).status(),
    (await ask({ "Content-Type": "application/json", Origin: WEB }, JSON.stringify({ question: "x".repeat(50_000) }))).status(),
  ];
  check("questions from another site, without an origin, not JSON, or too big are refused", codes.join() === "403,403,415,413", codes.join());
}

// 7h. repository link, import, export (ADR-074)
{
  const page = alice.page;
  await page.goto(WEB + "/dashboard?org=" + org.id);
  const token = async () => (await alice.ctx.cookies()).find(c => c.name === "nx_at").value;
  const get = async (path) => (await fetch(API + path, { headers: { Authorization: "Bearer " + await token() } })).json();
  const newProject = async (key) => (await api("/projects", { organizationId: org.id, name: key, key, visibility: "ORGANIZATION" }, await token())).id;
  const everyIssue = async (id) => {
    const all = [];
    for (let next = ""; next !== null;) {
      const part = await get(`/projects/${id}/issues?limit=100&sort=createdAt${next && "&cursor=" + encodeURIComponent(next)}`);
      all.push(...part.items);
      next = part.nextCursor ?? null;
    }
    return all;
  };
  const choose = (name, text) => page.setInputFiles("input[type=file]", { name, mimeType: "text/plain", buffer: Buffer.from(text) });
  const source = await newProject("IMP"), target = await newProject("IMT");

  // repository link and Code button
  await page.goto(WEB + `/projects/${source}`);
  check("no Code button without a repository", await page.locator(".code-menu").count() === 0);
  await page.goto(WEB + `/projects/${source}/settings`);
  const repository = page.locator("section.card", { hasText: "Code repository" });
  await repository.locator("input[name=url]").fill("https://github.com/acme/shop;id");
  await repository.locator("button").click();
  await repository.locator(".error").waitFor();
  check("an address with shell characters is refused and kept", (await repository.locator("input").inputValue()).endsWith(";id")
    && (await get(`/projects/${source}`)).repositoryUrl == null);
  await repository.locator("input[name=url]").fill("git@github.com:acme/shop.git");
  await repository.locator("button").click();
  await page.waitForFunction(() => document.querySelector("input[name=url]").value === "https://github.com/acme/shop");
  await alice.ctx.grantPermissions(["clipboard-read", "clipboard-write"], { origin: WEB });
  await page.goto(WEB + `/projects/${source}`);
  await page.click(".code-menu summary");
  const commands = await page.locator(".code-line code").allTextContents();
  check("Code offers HTTPS, SSH and the GitHub CLI", commands.join("|") === "git clone https://github.com/acme/shop.git|"
    + "git clone git@github.com:acme/shop.git|gh repo clone acme/shop", commands.join("|"));
  await page.click("button[aria-label='Copy the SSH command']");
  await page.waitForSelector("text=SSH command copied.");
  check("Copy copies exactly the command", (await page.evaluate(() => navigator.clipboard.readText())) === commands[1]);

  await page.setViewportSize({ width: 360, height: 800 });
  const panel = await page.locator(".code-panel").boundingBox();
  check("the Code panel fits a 360 px screen", panel.x >= 0 && panel.x + panel.width <= 360
    && await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), JSON.stringify(panel));
  await page.setViewportSize({ width: 1280, height: 720 });

  // GitHub file: preview, import, repeat
  await page.goto(WEB + `/projects/${source}/import`);
  check("the GitHub command names the linked repository", (await page.textContent(".command")).includes("--repo acme/shop "));
  const hostile = "<img src=x onerror=window.__pwned=1>";
  const gitHubFile = JSON.stringify([
    { number: 1, title: hostile, body: hostile, state: "CLOSED", stateReason: "NOT_PLANNED", createdAt: "2020-02-03T04:05:06Z",
      url: "https://github.com/acme/shop/issues/1", labels: [{ name: "bug", color: "d73a4a" }] },
    { number: 2, title: "Second", body: "", state: "OPEN", stateReason: "", createdAt: "2021-02-03T04:05:06Z",
      url: "https://github.com/acme/shop/issues/2", labels: [] },
  ]);
  await choose("wrong-name.csv", gitHubFile);   // recognized by its content
  await page.waitForSelector("text=2 new");
  check("the preview shows everything and imports nothing", (await page.textContent(".import-preview")).includes("New labels (1): bug")
    && (await page.textContent(".import-preview")).includes(hostile) && (await everyIssue(source)).length === 0
    && (await get(`/projects/${source}/labels`)).length === 0);
  await page.click("button:text-is('Import 2 issues')");
  await page.waitForSelector("text=Imported 2 issues.");
  const imported = await everyIssue(source);
  check("status, date and labels are imported", imported[0].status === "CANCELLED" && imported[0].createdAt.startsWith("2020-02-03T04:05:06")
    && imported[0].labels[0].color === "#D73A4A" && imported[1].status === "BACKLOG");
  await page.click("text=See the issues");
  await page.waitForSelector(".issue-list .row");
  check("imported text is only text", (await page.textContent(".issue-list")).includes(hostile) && !(await page.evaluate(() => window.__pwned)));
  await page.goto(WEB + `/projects/${source}/import`);
  await choose("issues.json", gitHubFile);
  await page.waitForSelector("button:text-is('Nothing new to import')");
  check("the same file again has nothing new", await page.locator("button:text-is('Nothing new to import')").isDisabled());

  // CSV: check the columns; the connection fails midway; importing again finishes
  const rows = Array.from({ length: 150 }, (_, i) => `K-${i};"Task ${i}";Done;"x, y"`);
  await choose("export.csv", "Issue key;Summary;Status;Labels\n" + rows.join("\n"));
  await page.waitForSelector("text=150 rows found");
  check("the columns are guessed", (await page.locator("select[name=title] option:checked").textContent()) === "Summary" && (await page.locator("select[name=id] option:checked").textContent()) === "Issue key");
  await page.fill("input[name=origin]", "jira");
  await page.route("**/import/batch", r => r.abort(), { times: 1 });
  await page.click("button:text-is('Preview')");
  await page.waitForSelector(".error[role=alert]");
  await page.click("button:text-is('Preview')");   // the same columns, without choosing the file again
  await page.waitForSelector("text=150 new");
  check("a preview that failed can be tried again", await page.isEnabled("input[type=file]")
    && await page.locator(".error[role=alert]").count() === 0);
  check("the preview says which dates could not be read", (await page.textContent(".import-preview .conflict")).includes("150 issues with no date"));
  let calls = 0;
  await page.route("**/import/batch", r => (++calls === 2 ? r.abort() : r.continue()));
  await page.click("button:text-is('Import 150 issues')");
  await page.waitForSelector(".error[role=alert]");
  check("a lost connection says how many were imported", (await page.textContent(".error[role=alert]")).includes("100 issues were confirmed")
    && (await everyIssue(source)).length === 102);
  await page.unroute("**/import/batch");
  await page.click("button:text-is('Import 150 issues')");
  await page.waitForSelector("text=100 had already been imported");
  check("importing again finishes without copies", (await everyIssue(source)).length === 152);
  await page.setInputFiles("input[type=file]", { name: "l.csv", mimeType: "text/csv", buffer: Buffer.from("ID,Title\n1,ação", "latin1") });
  await page.waitForSelector("text=Save this file as UTF-8");
  check("a file that would damage accents is refused", await page.locator("select[name=title]").count() === 0
    && await page.locator(".import-preview").count() === 0);

  // export -> another project -> the same issues; back into its own project -> nothing
  await page.goto(WEB + `/projects/${source}/settings`);
  const [download] = await Promise.all([page.waitForEvent("download"), page.click("a:text-is('Export issues')")]);
  const { readFile } = await import("node:fs/promises");
  const exported = await readFile(await download.path(), "utf8");
  const me = JSON.parse(Buffer.from((await token()).split(".")[1], "base64url")).sub;
  check("the export has every issue and no people", download.suggestedFilename() === "nexus-IMP-issues.json"
    && JSON.parse(exported).issues.length === 152 && !exported.includes(me) && me.length === 36 && !exported.includes("@e2e.test"));
  await page.goto(WEB + `/projects/${target}/import`);
  await choose("e.json", exported);
  await page.waitForSelector("text=152 new");
  await page.click("button:text-is('Import 152 issues')");
  await page.waitForSelector("text=Imported 152 issues.");
  // createdAt to the millisecond; order-independent, because issues of one batch can share it
  const content = (list) => JSON.stringify(list.map(i => JSON.stringify([i.title, i.description ?? null, i.status, i.priority,
    Date.parse(i.createdAt), i.labels.map(l => [l.name, l.color])])).sort());
  check("an export imports as the same issues", content(await everyIssue(source)) === content(await everyIssue(target)));
  await page.goto(WEB + `/projects/${source}/import`);
  await choose("e.json", exported);
  await page.waitForSelector("button:text-is('Nothing new to import')");
  check("an export brought back into its own project copies nothing", (await everyIssue(source)).length === 152);

  // who may
  const bobImport = await signIn(BOB);
  await bobImport.page.goto(WEB + `/projects/${source}/import`);
  await bobImport.page.setInputFiles("input[type=file]", { name: "i.json", mimeType: "text/plain", buffer: Buffer.from(gitHubFile) });
  await bobImport.page.waitForSelector("text=You do not have permission");
  check("a plain member cannot even preview an import", await bobImport.page.locator(".import-preview").count() === 0);
  await bobImport.ctx.close();
  const carolImport = await signIn(CAROL);
  const batch = (ctx, headers, data) => ctx.request.post(WEB + `/projects/${source}/import/batch`, { headers, data, maxRedirects: 0 });
  const one = JSON.stringify({ source: "CSV", dryRun: false, items: [{ externalId: "x", title: "x" }] });
  const json = { "Content-Type": "application/json", Origin: WEB };
  const refusals = [
    (await carolImport.page.goto(WEB + `/projects/${source}/import`)).status(),
    (await carolImport.ctx.request.get(WEB + `/projects/${source}/export`)).status(),
    (await batch(carolImport.ctx, json, one)).status(),
    (await batch(alice.ctx, { ...json, Origin: "https://evil.test" }, one)).status(),
    (await batch(alice.ctx, { ...json, "Content-Type": "text/plain" }, one)).status(),
    (await batch(alice.ctx, json, JSON.stringify({ source: "CSV", dryRun: false, items: ["x".repeat(1_100_000)] }))).status(),
  ];
  check("import and export refuse other organizations, other sites and huge bodies", refusals.join() === "404,404,404,403,415,413"
    && (await everyIssue(source)).length === 152, refusals.join());
  await carolImport.ctx.close();
  const log = [];
  for (let next = ""; next !== null && log.length < 1_000;) {
    const part = await get(`/organizations/${org.id}/audit-events?limit=100${next && "&cursor=" + encodeURIComponent(next)}`);
    log.push(...part.items);
    next = part.nextCursor ?? null;
  }
  check("every imported issue is audited, without its text", log.filter(e => e.type === "ISSUE_IMPORTED").length === 304
    && !/onerror|Task 1|acme|K-1/.test(JSON.stringify(log)), String(log.length));

  // LAST in this block (it fills the audit log): more issues than one file holds: no part may look like the whole project
  const large = await newProject("IML");
  for (let from = 0; from < 1260; from += 100) {
    const items = Array.from({ length: Math.min(100, 1260 - from) }, (_, i) => ({ externalId: `L-${from + i}`, title: `Large ${from + i}` }));
    await api(`/projects/${large}/issue-imports`, { source: "CSV", dryRun: false, items }, await token());
  }
  await page.goto(WEB + `/projects/${large}/settings`);
  const parts = [];
  for (const button of ["Export issues", "Download export part 2"]) {
    const [file] = await Promise.all([page.waitForEvent("download"), page.click(`a:text-is('${button}')`)]);
    parts.push({ name: file.suggestedFilename(), text: await readFile(await file.path(), "utf8") });
    if (parts.length === 1) {
      await page.waitForSelector("text=The export is not complete.");
    }
  }
  await page.waitForSelector("text=The export is complete, in 2 files.");
  const ids = parts.map(part => JSON.parse(part.text).issues.map(i => i.id));
  check("a large export has every issue once, in named parts", ids.map(list => list.length).join() === "1250,10"
    && new Set(ids.flat()).size === 1260 && parts.map(part => part.name).join() === "nexus-IML-issues-part-1.json,nexus-IML-issues-part-2.json"
    && await page.locator("text=The export is not complete.").count() === 0, parts.map(part => part.name).join());
  const direct = await alice.ctx.request.get(WEB + `/projects/${large}/export`);
  check("a part downloaded from its address has a name that says so",
    direct.headers()["content-disposition"].includes("nexus-IML-issues-partial.json"));
  const warned = [];
  for (const part of parts) {
    await page.goto(WEB + `/projects/${target}/import`);
    await choose("part.json", part.text);
    await page.waitForSelector(".import-preview .conflict");
    warned.push(await page.textContent(".import-preview .conflict"));
  }
  check("importing a part warns that there are others", warned[0].includes("the project has more issues")
    && warned[1].includes("Import the other parts too"));
}

// A missed realtime event still refreshes visible comments while later pages remain unloaded.
{
  const issue = await api("/issues", { projectId: PRJ, title: "Paginated comments" }, seedToken);
  const comments = `/issues/${issue.id}/comments`;
  const first = await api(comments, { body: "First comment before reconciliation" }, seedToken);
  for (let i = 0; i < 100; i++) {
    await api(comments, { body: `Pagination sample ${i}` }, seedToken);
    await new Promise(resolve => setTimeout(resolve, 40));
  }
  const viewer = await signIn(BOB);
  await viewer.page.route("**/events/projects/**", route => route.fulfill({ status: 204 }));
  await viewer.page.goto(WEB + "/issues/" + issue.id);
  await viewer.page.waitForSelector("button:text-is('Show more comments')");
  const edit = await fetch(API + comments + "/" + first.id, {
    method: "PATCH", headers: { "Content-Type": "application/json", Authorization: "Bearer " + seedToken },
    body: JSON.stringify({ body: "First comment after reconciliation", expectedVersion: 0 }),
  });
  await viewer.page.waitForSelector("text=First comment after reconciliation", { timeout: 15_000 });
  check("a visible comment refreshes after a missed event while more pages remain",
    edit.ok && await viewer.page.locator("button:text-is('Show more comments')").isVisible());

  // My new comment belongs to a page that is not loaded: refreshing must not remove it.
  const mine = viewer.page.locator(".comment", { hasText: "Mine, past the loaded page" });
  const refreshes = () => viewer.page.waitForResponse(r => r.url().includes(`/issues/${issue.id}/comments`), { timeout: 15_000 });
  await viewer.page.locator(".issue-comments textarea").last().fill("Mine, past the loaded page");
  await viewer.page.click("button:text-is('Comment')");
  await mine.waitFor();
  await refreshes();
  await refreshes();
  await viewer.page.waitForTimeout(500);
  const stayed = await mine.count();
  await viewer.page.click("button:text-is('Show more comments')");
  await viewer.page.waitForSelector("text=Pagination sample 99");
  await refreshes();
  await viewer.page.waitForTimeout(500);
  check("a new comment past the loaded pages stays, and only once", stayed === 1 && await mine.count() === 1,
    `${stayed}, then ${await mine.count()}`);

  // ADR-070: a forgotten tab must not keep the session alive.
  const cookieOf = async (name) => (await viewer.ctx.cookies()).find(c => c.name === name)?.value;
  const refreshToken = await cookieOf("nx_rt");
  const expired = "e30." + Buffer.from(JSON.stringify({ exp: 1 })).toString("base64url") + ".sig";
  await viewer.ctx.addCookies([{ name: "nx_at", value: expired, url: WEB, httpOnly: true, sameSite: "Strict" }]);
  let posts = 0;
  viewer.page.on("request", r => { if (r.method() === "POST") posts++; });
  const refused = [await refreshes(), await refreshes()];
  await viewer.page.waitForTimeout(500);
  check("refreshing comments in the background never renews the session", refused.every(r => r.status() === 401)
    && posts === 0 && await cookieOf("nx_rt") === refreshToken && await cookieOf("nx_at") === expired,
    `${refused.map(r => r.status())}, ${posts} posts`);
  await viewer.ctx.close();
}

// 8. LAST (locks login from this address for a minute): forging X-Forwarded-For does not escape the per-IP limit
if (process.env.NEXUS_E2E_SKIP_RATE_LIMIT !== "true") {
  // The limiter is a weighted sliding window over clock-aligned minutes (ADR-035/037): it assumes
  // the previous minute's requests were spread evenly. A burst that CROSSES a minute boundary is
  // undercounted - with ~15 attempts before the boundary, 31 get through (CI, PR #119). So start
  // just after a boundary (the cluster shares this host's clock), at least 62 s after the logins
  // above: both previous buckets are then empty and the loop (~10 s) stays inside one minute.
  const earliest = Date.now() + 62_000;
  const start = Math.ceil(earliest / 60_000) * 60_000 + 1_000;
  await new Promise(r => setTimeout(r, start - Date.now()));
  const ctx = await browser.newContext(); const page = await ctx.newPage();
  let limitedAt = -1;
  for (let i = 0; i < 32 && limitedAt < 0; i++) {
    await page.setExtraHTTPHeaders({ "X-Forwarded-For": "203.0.113." + (i + 1) });
    await page.goto(WEB + "/login");
    await page.fill("input[name=email]", "stuffing-" + run + "-" + i + "@e2e.test");
    await page.fill("input[name=password]", "whatever-123");
    await page.click("button:has-text('Sign in')");
    await page.waitForSelector(".error[role=alert]");
    if ((await page.textContent(".error[role=alert]")).includes("Too many attempts")) limitedAt = i;
  }
  // Inside one minute with empty previous buckets the cut comes at attempt 31 exactly. Forging the
  // header would mean it never comes at all. A loop slow enough to reach the next minute would make
  // the result meaningless, so it is reported as such.
  const sameMinute = Math.floor(Date.now() / 60_000) === Math.floor(start / 60_000);
  check("forged X-Forwarded-For cannot escape the per-IP login limit (30/min)", sameMinute && limitedAt >= 0 && limitedAt <= 30,
    (sameMinute ? "" : "loop crossed a minute boundary; ") + "limited at attempt " + (limitedAt + 1));
  await ctx.close();
}

await browser.close();
const failed = results.filter(r => !r.ok).length;
console.log("\n" + (results.length - failed) + "/" + results.length + " passed");
process.exit(failed ? 1 : 0);
