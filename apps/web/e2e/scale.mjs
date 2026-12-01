import { chromium } from "playwright";

/**
 * Browser test of the pages that matter with many projects, people and incidents (ADR-075). Like
 * smoke.mjs, it needs the API, its database and the web app running, and seeds its own data.
 *
 *   NEXUS_E2E_WEB=http://127.0.0.1:13000 NEXUS_E2E_API=http://127.0.0.1:18080 node e2e/scale.mjs
 *
 * It creates 13 accounts, so start a THROWAWAY API with --nexus.security.rate-limit.enabled=false.
 * smoke.mjs tests those limits and needs them on: use separate environments.
 */
const WEB = process.env.NEXUS_E2E_WEB ?? "http://127.0.0.1:3000";
const API = process.env.NEXUS_E2E_API ?? "http://127.0.0.1:8080";
const run = Date.now().toString(36);
const PASSWORD = "s3cret1234";

async function call(method, path, body, token) {
  const r = await fetch(API + path, {
    method, body: body && JSON.stringify(body),
    headers: { ...(body ? { "Content-Type": "application/json" } : {}), ...(token ? { Authorization: "Bearer " + token } : {}) },
  });
  if (!r.ok) throw new Error(`seed ${method} ${path} -> ${r.status} ${await r.text()}`);
  return r.status === 204 || r.headers.get("content-length") === "0" ? null : r.json().catch(() => null);
}
const email = (name) => `${name}-${run}@e2e.test`;
async function person(name, displayName = name) {
  const { id } = await call("POST", "/auth/register", { email: email(name), password: PASSWORD, displayName });
  return { id, email: email(name) };
}
const tokenOf = async (who) => (await call("POST", "/auth/login", { email: who.email, password: PASSWORD })).accessToken;

const owner = await person("owner", "Olga Owner"), outsider = await person("outsider");
const member = await person("member", "João Araújo");
const others = [];
for (let i = 0; i < 10; i++) others.push(await person("p" + i, `Person ${i}`));
const token = await tokenOf(owner);
await call("POST", "/organizations", { name: "Other", slug: "other-" + run }, await tokenOf(outsider));
const org = (await call("POST", "/organizations", { name: "Scale", slug: "scale-" + run }, token)).id;
for (const one of [member, ...others]) await call("POST", `/organizations/${org}/members`, { email: one.email, role: "MEMBER" }, token);
const project = async (name, key, visibility = "ORGANIZATION") =>
  (await call("POST", "/projects", { organizationId: org, name, key, visibility }, token)).id;
const notify = await project("Notificações", "NOTIF"), shop = await project("Loja virtual", "LOJA");
const secret = await project("Loja secreta", "SECRET", "PRIVATE"), old = await project("Loja antiga", "OLD");
await call("POST", `/projects/${old}/archive`, null, token);
for (let i = 0; i < 32; i++) {
  await call("POST", `/projects/${i % 2 ? notify : shop}/incidents`, { title: `Incident number ${i}` }, token);
}
await call("POST", `/projects/${secret}/incidents`, { title: "Secret incident" }, token);
const solved = await call("POST", `/projects/${shop}/incidents`, { title: "Solved incident" }, token);
await call("POST", `/projects/${shop}/incidents/${solved.id}/status`, { status: "RESOLVED", expectedVersion: 0 }, token);
const issue = (await call("POST", "/issues", { projectId: shop, title: "Assign me" }, token)).id;

const results = [];
const check = (name, ok, detail = "") => {
  results.push(ok);
  console.log((ok ? "PASS " : "FAIL ") + name + (detail ? " - " + detail : ""));
};
const browser = await chromium.launch({ channel: "chrome" });
async function signIn(who) {
  const ctx = await browser.newContext();
  const page = await ctx.newPage();
  await page.goto(WEB + "/login");
  await page.fill("input[name=email]", who.email);
  await page.fill("input[name=password]", PASSWORD);
  await page.click("button:has-text('Sign in')");
  await page.waitForURL("**/dashboard", { timeout: 15_000 });
  return page;
}
const page = await signIn(owner), memberPage = await signIn(member);
const projects = `${WEB}/projects?org=${org}`;
const listed = (p) => p.locator(".project-list .row-title").allTextContents();
async function search(p, text) {
  await p.fill("input[name=q]", text);
  await Promise.all([p.waitForURL((url) => url.searchParams.get("q") === text), p.click("button:has-text('Search')")]);
}

// projects: search and archived
await page.goto(projects);
check("archived projects are not in the first list", !(await listed(page)).includes("Loja antiga") && (await listed(page)).length === 3);
await search(page, "notificacoes");
check("a search ignores accents", (await listed(page)).join() === "Notificações");
check("the search stays in the field", (await page.inputValue("input[name=q]")) === "notificacoes");
await search(page, "loja");
await Promise.all([page.waitForURL("**view=archived**"), page.click("a:text-is('Archived')")]);
check("the archived list keeps the search", (await listed(page)).join() === "Loja antiga" && page.url().includes("q=loja"));
await search(page, "nothing <b>here</b>");
check("no match says so, in the archived list too", (await page.textContent("main")).includes("No archived project matches"));
await page.click("text=Clear the search");
await page.waitForURL((url) => !url.searchParams.has("q"));
check("clearing the search stays in the archived list", page.url().includes("view=archived") && (await listed(page)).join() === "Loja antiga");
await memberPage.goto(projects + "&q=loja");
check("a member's search never finds a private project", (await listed(memberPage)).join() === "Loja virtual");

// incidents of the organization
await page.goto(`${WEB}/dashboard?org=${org}`);
await Promise.all([page.waitForURL(`**/organizations/${org}/incidents`), page.click("section:has-text('Unresolved incidents') a:has-text('See all')")]);
const titles = (p) => p.locator(".box .row-title").allTextContents();
const first = await titles(page);
check("the dashboard leads to every unresolved incident, newest first", first.length === 30 && first[0] === "Secret incident"
  && !first.includes("Solved incident"), String(first.length));
const badge = await page.locator(".row > .badge").first().boundingBox();
check("the severity badge is a pill, not a circle", badge.width > badge.height * 1.5, JSON.stringify(badge));
await Promise.all([page.waitForURL("**cursor=**"), page.click("a:text-is('Older')")]);
const second = await titles(page);
check("the second page has the rest, with no repeats", second.length === 3 && new Set([...first, ...second]).size === 33, String(second.length));
await page.goto(`${WEB}/organizations/${org}/incidents?view=all`);
check("All includes resolved incidents", (await titles(page))[0] === "Solved incident");
await page.goto(`${WEB}/organizations/${org}/incidents?cursor=broken`);
check("a broken cursor goes back to the first page", !page.url().includes("cursor") && (await titles(page)).length === 30);
await page.click(".box .row-title >> nth=0");
await page.waitForURL(`**/projects/${secret}/incidents/*`);
check("an incident opens in its project", (await page.textContent("main")).includes("Secret incident"));
await memberPage.goto(`${WEB}/organizations/${org}/incidents`);
check("a member never sees a private project's incident", !(await memberPage.textContent("main")).includes("Secret"));
const outsiderPage = await signIn(outsider);
check("another organization's incidents are 404", (await outsiderPage.goto(`${WEB}/organizations/${org}/incidents`)).status() === 404);

// assignee search
const assigned = async () => (await call("GET", `/issues/${issue}`, null, token)).assigneeId;
await page.goto(`${WEB}/issues/${issue}`);
const names = () => page.locator("select[name=assigneeId] option").allTextContents();
const find = "input[aria-label='Find a person to assign']";
check("with 12 people there is a search", (await names()).length === 13 && await page.locator(find).count() === 1);
await page.fill(find, "joao");
check("it ignores accents and counts", (await names()).join() === "No one,João Araújo"
  && (await page.textContent(".assignee [role=status]")).includes("1 person"));
await page.press(find, "Enter");
await page.waitForTimeout(500);
check("Enter in the search saves nothing", !(await assigned()) && (await page.inputValue(find)) === "joao");
await page.selectOption("select[name=assigneeId]", member.id);
await page.fill(find, "Person 3");
check("another search keeps the chosen person", (await page.inputValue("select[name=assigneeId]")) === member.id
  && (await names()).join() === "No one,João Araújo,Person 3");
await page.fill(find, "zzz");
await page.click("button:text-is('Update')");
for (let i = 0; i < 40 && !(await assigned()); i++) await page.waitForTimeout(100);
check("saving during a search assigns the chosen person", (await assigned()) === member.id);
await page.reload();
check("the saved person is selected after a reload", (await page.inputValue("select[name=assigneeId]")) === member.id);

// 360 px
await page.setViewportSize({ width: 360, height: 800 });
for (const path of [projects.slice(WEB.length), `/organizations/${org}/incidents`, `/issues/${issue}`, `/dashboard?org=${org}`]) {
  await page.goto(WEB + path);
  check("no sideways scroll at 360 px: " + path.split("?")[0].replace(/[0-9a-f-]{36}/, "{id}"),
    await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
}
if (process.env.NEXUS_E2E_SHOTS) {
  for (const [name, path] of [["projects", projects.slice(WEB.length)], ["incidents", `/organizations/${org}/incidents`], ["issue", `/issues/${issue}`]]) {
    for (const width of [360, 1280]) {
      await page.setViewportSize({ width, height: 800 });
      await page.goto(WEB + path);
      await page.screenshot({ path: `${process.env.NEXUS_E2E_SHOTS}/up-${name}-${width}.png` });
    }
  }
}
await browser.close();
console.log(`\n${results.filter(Boolean).length}/${results.length} passed`);
process.exit(results.every(Boolean) ? 0 : 1);
