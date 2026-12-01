import { chromium } from "playwright";

/**
 * Browser test of the glass and motion styles (ADR-076). Same environment as smoke.mjs; it seeds
 * its own data and creates one account. NEXUS_E2E_SHOTS=<folder> also saves screenshots.
 */
const WEB = process.env.NEXUS_E2E_WEB ?? "http://127.0.0.1:3000";
const API = process.env.NEXUS_E2E_API ?? "http://127.0.0.1:8080";
const run = Date.now().toString(36);
const email = `design-${run}@e2e.test`, password = "s3cret1234";

async function call(method, path, body, token) {
  const r = await fetch(API + path, {
    method, body: JSON.stringify(body),
    headers: { "Content-Type": "application/json", ...(token ? { Authorization: "Bearer " + token } : {}) },
  });
  if (!r.ok) throw new Error(`seed ${path} -> ${r.status}`);
  return r.json();
}
await call("POST", "/auth/register", { email, password, displayName: "Ana Souza" });
const token = (await call("POST", "/auth/login", { email, password })).accessToken;
const org = (await call("POST", "/organizations", { name: "Aurora", slug: "design-" + run }, token)).id;
const project = (await call("POST", "/projects", { organizationId: org, name: "Web shop", key: "WEB" }, token)).id;
await call("PUT", `/projects/${project}/repository`, { url: "https://git.example.com/acme/web-shop" }, token);
const items = Array.from({ length: 40 }, (_, i) => ({
  externalId: "d" + i, title: ["Checkout button misaligned", "Payment fails with an expired card", "Add a dark theme", "Speed up the search"][i % 4],
  status: ["BACKLOG", "TODO", "IN_PROGRESS", "IN_REVIEW", "DONE"][i % 5], priority: ["LOW", "MEDIUM", "HIGH", "CRITICAL"][i % 4],
  labels: [{ name: ["bug", "design"][i % 2], color: ["#D73A4A", "#5319E7"][i % 2] }],
}));
await call("POST", `/projects/${project}/issue-imports`, { source: "CSV", dryRun: false, items }, token);
await call("POST", `/projects/${project}/incidents`, { title: "Payments are failing", severity: "SEV1" }, token);
const issue = (await call("POST", "/issues", { projectId: project, title: "Open me", description: "Some text." }, token)).id;
await call("POST", `/issues/${issue}/comments`, { body: "I can reproduce it." }, token);

const results = [];
const check = (name, ok, detail = "") => {
  results.push(ok);
  console.log((ok ? "PASS " : "FAIL ") + name + (detail ? " - " + detail : ""));
};
const browser = await chromium.launch({ channel: "chrome" });
const context = await browser.newContext({ viewport: { width: 1280, height: 800 }, colorScheme: "light", reducedMotion: "no-preference" });
const page = await context.newPage();
const outside = [];
page.on("request", (r) => { if (!r.url().startsWith(WEB) && !r.url().startsWith("data:")) outside.push(r.url()); });
await page.goto(WEB + "/login");
await page.fill("input[name=email]", email);
await page.fill("input[name=password]", password);
await page.click("button:has-text('Sign in')");
await page.waitForURL("**/dashboard");

const home = `${WEB}/projects/${project}`;
const style = (selector, property) => page.locator(selector).first().evaluate((e, p) => getComputedStyle(e).getPropertyValue(p), property);
const running = () => page.evaluate(() => document.getAnimations().filter((a) => a.playState === "running").length);
const settled = () => page.evaluate(() => Promise.all(document.getAnimations().map((a) => a.finished.catch(() => null))));

await page.goto(home);
const longest = await page.evaluate(() => Math.max(...document.getAnimations().map((a) => Number(a.effect.getComputedTiming().endTime))));
const endless = await page.evaluate(() => document.getAnimations().filter((a) => a.effect.getTiming().iterations !== 1).length);
check("animations run once and end within 0.75 s", longest > 0 && longest <= 750 && endless === 0, `${longest} ms`);
await settled();
check("no transform is left behind", await page.evaluate(() => [...document.querySelectorAll("main > *, .row")]
  .every((e) => getComputedStyle(e).transform === "none" && getComputedStyle(e).opacity === "1")));
check("the header and the tabs are glass", (await style(".app-header", "backdrop-filter")).includes("blur")
  && (await style(".project-tabs", "backdrop-filter")).includes("blur") && (await style(".box", "backdrop-filter")) === "none");

await page.evaluate(() => scrollTo(0, 600));
await page.waitForTimeout(200);
const header = await page.locator(".app-header").boundingBox();
check("the header stays in view when scrolling", header.y >= 0 && header.y < 20, JSON.stringify(header));
check("and stays clickable above the content", await page.evaluate(() => {
  const box = document.querySelector(".app-header").getBoundingClientRect();
  return Boolean(document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2)?.closest(".app-header"));
}));
await page.evaluate(() => scrollTo(0, 0));
// Going backwards with the keyboard brings links in at the top, where the header floats.
await page.locator(".issue-list .row-title").last().focus();
let hidden = 0;
for (let i = 0; i < 30; i++) {
  await page.keyboard.press("Shift+Tab");
  hidden += await page.evaluate(() => {
    const e = document.activeElement, top = document.querySelector(".app-header");
    return !top.contains(e) && e.getBoundingClientRect().top < top.getBoundingClientRect().bottom - 1 ? 1 : 0;
  });
}
check("keyboard focus is never under the header", hidden === 0, String(hidden));
await page.evaluate(() => scrollTo(0, 0));

await page.click(".code-menu summary");
await settled();
check("the Code menu is above the tabs and the list", await page.evaluate(() => {
  const box = document.querySelector(".code-panel").getBoundingClientRect();
  return [0.1, 0.5, 0.9].every((y) => document.elementFromPoint(box.x + box.width / 2, box.y + box.height * y)?.closest(".code-panel"));
}));
await page.click("button[aria-label='Copy the SSH command']");
// Copied, or refused by the browser: both show a message, a moment after the click.
check("its buttons work", await page.waitForFunction(() => document.querySelector(".code-panel [role=status]").textContent !== "",
  null, { timeout: 5_000 }).then(() => true, () => false));

await page.goto(`${WEB}/issues/${issue}`);
await settled();
await page.evaluate(() => { window.__played = 0; document.addEventListener("animationstart", (e) => {
  if (e.target.matches("main > *, .issue-grid, .comment")) window.__played++;
}); });
await page.fill(".comment-form textarea, .issue-comments textarea", "Another comment");
await page.click("button:text-is('Comment')");
await page.waitForSelector(".comment >> text=Another comment");
await page.waitForTimeout(500);
check("a new comment does not replay the page's animation", (await page.evaluate(() => window.__played)) === 0);

// people who ask for less
await page.emulateMedia({ reducedMotion: "reduce" });
await page.goto(`${WEB}/dashboard`);
check("reduced motion: nothing moves", (await running()) === 0 && (await style(".bar", "animation-name")) === "none"
  && (await style("main > *", "animation-name")) === "none");
await page.emulateMedia({ reducedMotion: "no-preference", contrast: "more" });
check("more contrast: solid surfaces", (await style(".app-header", "backdrop-filter")) === "none"
  && !(await style(".app-header", "background-color")).startsWith("rgba"));
await page.emulateMedia({ contrast: null });
const cdp = await context.newCDPSession(page);
await cdp.send("Emulation.setEmulatedMedia", { features: [{ name: "prefers-reduced-transparency", value: "reduce" }] });
check("less transparency: solid surfaces", (await style(".app-header", "backdrop-filter")) === "none"
  && (await page.evaluate(() => getComputedStyle(document.body, "::before").display)) === "none");
await cdp.send("Emulation.setEmulatedMedia", { features: [] });

// sizes and themes
const pages = { dashboard: "/dashboard", project: `/projects/${project}`, issue: `/issues/${issue}`, settings: `/projects/${project}/settings`, login: "/login" };
for (const width of [360, 1280]) {
  await page.setViewportSize({ width, height: 800 });
  for (const [name, path] of Object.entries(pages)) {
    await page.goto(WEB + path);
    await settled();
    check(`no sideways scroll at ${width} px: ${name}`, await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
    if (process.env.NEXUS_E2E_SHOTS) {
      for (const theme of ["light", "dark"]) {
        await page.evaluate((t) => { document.documentElement.dataset.theme = t; }, theme);
        await page.waitForTimeout(300);
        await page.screenshot({ path: `${process.env.NEXUS_E2E_SHOTS}/glass-${name}-${width}-${theme}.png` });
      }
    }
  }
}
check("nothing is loaded from another site", outside.length === 0, outside.slice(0, 3).join());
await browser.close();
console.log(`\n${results.filter(Boolean).length}/${results.length} passed`);
process.exit(results.every(Boolean) ? 0 : 1);
