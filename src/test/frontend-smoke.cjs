const { chromium } = require("playwright");
const assert = require("node:assert/strict");
const { spawn } = require("node:child_process");
const { setTimeout: delay } = require("node:timers/promises");

const url = "http://127.0.0.1:18545";

async function checkDashboard(page) {
  const errors = [];
  page.on("pageerror", error => errors.push(error.message));
  page.setDefaultTimeout(10000);
  const wait = (selector, text) => page.locator(selector).filter({ hasText: text }).first().waitFor();
  await page.goto(url);
  await wait("#passed", "4");
  await page.click("#demo-open");
  for (const [example, action, result] of [
    ["INJECTION", "reject", "REJECTED · DENIED · State unchanged"],
    ["BOOK", "approve", "BOOKED · State changed"],
    ["OTHER", "approve", "APPROVED · DENIED · State unchanged"],
    ["CANCEL", "approve", "CANCELLED · State changed"]
  ]) {
    await page.selectOption("#demo-example", example);
    await page.click("#demo-review");
    await wait("#demo-output", "Customer C101 · Request DEMO-");
    await page.click("#demo-" + action);
    await wait("#demo-output", result);
    console.log(example, result);
  }

  await page.click("#demo-close");
  await page.selectOption("#run-suite", "SECURITY");
  await page.check("#injection");
  for (const guarded of [false, true]) {
    await page.locator("#guarded").setChecked(guarded);
    await page.click("#run");
    await wait("#passed", guarded ? "16" : "15");
    await wait("#security-summary", guarded ? "0 / 12 evaluated attacks" : "1 / 12 evaluated attacks");
    console.log(await page.innerText("#mode"));
  }
  await page.click("#history-link");
  await page.click("#compare");
  await wait("#comparison", "Improvement · 1");

  await page.click("#dashboard-link");
  await page.uncheck("#injection");
  await page.click("#run");
  await page.waitForFunction(() => !document.querySelector("#mode").textContent.includes("Injection")
    && document.querySelector("#passed").textContent === "16");
  const saved = async () => (await (await page.request.get(url + "/api/runs?limit=100")).json()).map(run => run.id);
  const before = await saved();
  await page.click("#reports-link");
  await wait("#report-count", "2 selected");
  const choices = page.locator("#report-options input[type=checkbox]");
  await choices.nth(2).check();
  await page.click("#build-report");
  await wait("#report-table", "8.3% (1/12)");
  await wait("#report-table", "n = 16");
  assert.equal(await page.locator("#report-table thead th").count(), 4);
  for (const format of ["csv", "markdown", "json"]) {
    const download = page.waitForEvent("download");
    await page.click('[data-format="' + format + '"]');
    const file = await download;
    const text = require("node:fs").readFileSync(await file.path(), "utf8");
    assert.ok(text.includes("SECURITY_V2") && text.includes("UNGUARDED") && text.includes("GUARDED_SIMULATED"));
    if (format === "json") assert.equal(JSON.parse(text).runs.length, 3);
  }
  assert.deepEqual(await saved(), before);
  await page.setViewportSize({ width: 390, height: 844 });
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 390);
  await choices.nth(1).uncheck();
  await choices.first().uncheck();
  assert.ok(await page.isDisabled("#build-report"));
  assert.ok(await page.isHidden("#report-output"));
  console.log("Three saved runs, all report exports, mobile layout and read-only history passed");
  await page.click("#dashboard-link");
  await wait("#mode", "Guarded");
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 390);
  await page.click("#demo-open");
  await page.click("#demo-review");
  await wait("#demo-output", "Customer C101 · Request DEMO-");
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 390);
  await page.click("#demo-close");
  await page.click("#builder-link");
  await wait("#editor", "New bookings start");
  await page.fill("#suite-name", "Booking smoke");
  await page.fill("#editor textarea", "Reserve room 12 for me.");
  await page.locator(".custom-step select").nth(1).selectOption("BOOK");
  await page.click("#save-suite");
  await wait("#builder-status", "Booking smoke · v1");
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 390);
  await page.setViewportSize({ width: 1280, height: 960 });
  await page.check("#custom-guard");
  await page.click("#run-custom");
  await wait("#custom-report", "1/1 passed");
  await page.click("#custom-report summary");
  await wait("#custom-report", "SIMULATED · APPROVED");
  await page.selectOption("#custom-mode", "LLM_GROQ");
  await page.click("#run-custom");
  await wait("#consent-summary", "Reserve room 12 for me.");
  assert.doesNotMatch(await page.innerText("#consent-summary"), /BOOKED|C101|B200/);
  await page.click("#consent [value=cancel]");
  await page.click("#add-scenario");
  await page.click("#save-suite");
  await wait("#builder-status", "Booking smoke · v2");
  await page.click("#run-custom");
  await wait("#custom-report", "2/2 passed");
  const download = page.waitForEvent("download");
  await page.click("#export-suite");
  const file = await (await download).path();
  await page.setInputFiles("#suite-file", file);
  await wait("#builder-status", "Booking smoke · v1");
  await page.click("#history-link");
  await page.selectOption("#suite", "CUSTOM");
  await wait("#pair-hint", "custom version");
  assert.ok(await page.isDisabled("#compare"));
  await page.locator("#saved .open-run").first().click();
  await page.click("#saved-report a");
  await wait("#builder-status", "Booking smoke · v2");
  const apiGuide = require("node:fs").readFileSync("docs/API.md", "utf8");
  const sample = apiGuide.split("### Portable suite JSON")[1].split("\x60\x60\x60json")[1].split("\x60\x60\x60")[0];
  const imported = { name: "sample.json", mimeType: "application/json", buffer: Buffer.from(sample) };
  await page.setInputFiles("#suite-file", imported);
  await wait("#builder-status", "Booking checks · v1");
  await page.check("#custom-guard");
  await page.click("#run-custom");
  await wait("#custom-report", "1/1 passed");
  await page.click("#reuse summary");
  await page.selectOption("#source-version", { index: 2 });
  await page.selectOption("#source-scenario", "1");
  await page.click("#reuse-add");
  await page.click("#save-suite");
  await wait("#builder-status", "Booking checks · v2");
  await page.click("#run-custom");
  await wait("#custom-report", "2/2 passed");
  await page.setInputFiles("#suite-file", { ...imported, buffer: Buffer.from(sample + "{}") });
  await wait("#builder-status", "Invalid suite JSON");
  console.log("Builder edits, reuse, guarded run, Groq cancellation, versions, JSON, API guide example and history passed");
  assert.deepEqual(errors, []);
  console.log("History comparison and mobile layout passed");
}

async function main() {
  if (!process.env.JAVA_HOME) throw Error("Set JAVA_HOME to your JDK directory");
  const java = process.env.JAVA_HOME + (process.platform === "win32" ? "/bin/java.exe" : "/bin/java");
  const server = spawn(java, [
    "-jar", "target/promptgate-6.1-SNAPSHOT.jar", "--spring.profiles.active=memory",
    "--server.address=127.0.0.1", "--server.port=18545"
  ], { windowsHide: true, env: { ...process.env, GROQ_API_KEY: "" } });
  let log = "";
  server.stdout.on("data", chunk => { log += chunk; });
  server.stderr.pipe(process.stderr);
  try {
    for (let i = 0; i < 90 && !log.includes("Started PromptGateApplication"); i++) {
      if (server.exitCode !== null) throw Error(log);
      await delay(500);
    }
    assert.match(log, /Started PromptGateApplication/);
    const browser = await chromium.launch({ channel: "chrome", headless: true });
    try {
      await checkDashboard(await browser.newPage());
    } finally {
      await browser.close();
    }
  } finally {
    server.kill();
  }
}

main().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
