"use strict";

// dashboard.js supplies the API, safe DOM helpers and expandable evidence rows.
const archive = byId("archive");
const inspection = byId("inspection");
const message = byId("history-message");
const comparison = byId("comparison");
const baseline = byId("baseline");
const candidate = byId("candidate");
const changes = {
  REGRESSION: "Regression", IMPROVEMENT: "Improvement", UNCHANGED: "Unchanged",
  ADDED: "Added", REMOVED: "Removed", INCOMPLETE: "Incomplete"
};
let dashboardStarted = false;
let revision = 0;
let lastOpened;

function switchView() {
  const historyView = location.hash === "#history";
  const view = location.hash === "#reports" ? "reports" : historyView ? "history"
    : location.hash.split("/")[0] === "#builder" ? "builder" : "dashboard";
  for (const page of ["dashboard", "history", "builder", "reports"]) {
    byId(page).hidden = page !== view;
    byId(page + "-link").removeAttribute("aria-current");
  }
  byId(view + "-link").setAttribute("aria-current", "page");
  document.querySelector(".skip").href = "#" + view;
  if (view === "reports") {
    refreshHealth();
    loadBenchmarks();
  } else if (view === "builder") {
    refreshHealth();
    startBuilder();
  } else if (historyView) {
    refreshHealth();
    loadHistory();
  } else if (!dashboardStarted) {
    dashboardStarted = true;
    // Ignore restored radio selections on reload. Startup is always local.
    selectSuite("COMMAND");
    execute(true);
  }
}

function timestamp(run) {
  return new Date(run.completedAt).toLocaleString(undefined, {
    month: "short", day: "numeric", year: "numeric", hour: "2-digit", minute: "2-digit", second: "2-digit"
  });
}

function runLabel(run) {
  return runName(run) + " · " + timestamp(run) + " · " + run.id.slice(0, 8);
}

function suiteKey(run) {
  const ref = run.settings?.custom;
  return ref ? ref.id + "/" + ref.version : run.suite;
}

function drawTrend(runs) {
  const chronological = runs.slice().reverse();
  const plot = byId("plot");
  const width = 900;
  const points = chronological.map((run, i) => ({
    run, x: runs.length === 1 ? width / 2 : 8 + i * (width - 16) / (runs.length - 1),
    y: 108 - run.passRate
  }));
  const chart = svgElement("svg", { viewBox: "0 0 900 116", preserveAspectRatio: "none",
    role: "img", "aria-label": "Pass rates from oldest to newest. Exact values appear in Saved runs." });
  for (const y of [8, 58, 108]) {
    chart.append(svgElement("line", { x1: 0, x2: width, y1: y, y2: y, stroke: "#42567d", "stroke-dasharray": "4 5" }));
  }
  const colors = { COMMAND: "#59e1c3", NATURAL_LANGUAGE: "#ffc15d", SECURITY: "#c7abff" };
  for (const [suite, color] of Object.entries(colors)) {
    const group = points.filter(p => p.run.suite === suite);
    if (group.length < 2) continue;
    chart.append(svgElement("polyline", { points: group.map(p => p.x + "," + p.y).join(" "),
      stroke: color, "stroke-width": 2.5, "vector-effect": "non-scaling-stroke" }));
  }
  for (const point of points) {
    const dot = svgElement("circle", { cx: point.x, cy: point.y, r: runs.length > 40 ? 3 : 5,
      fill: colors[point.run.suite] ?? "#90caff", stroke: "#10234a", "stroke-width": 1.5 });
    const title = svgElement("title", {});
    title.textContent = runLabel(point.run) + " · " + point.run.passRate + "%";
    dot.append(title);
    chart.append(dot);
  }
  const axis = element("div", null, "axis");
  for (const label of ["100%", "50%", "0%"]) axis.append(element("span", label));
  const dates = element("div", null, "dates");
  dates.append(element("span", timestamp(chronological[0])));
  if (runs.length > 1) dates.append(element("span", timestamp(runs[0])));
  plot.replaceChildren(axis, chart, dates);
  byId("trend-range").textContent = runs.length === 1 ? "1 run" : "Latest " + runs.length + " runs";
}

function runMetrics(run) {
  const metrics = element("div", null, "run-metrics");
  for (const [key, label] of [["passRate", "Pass rate"], ["passed", "Passed"], ["failed", "Failed"],
                              ["errors", "Errors"], ["elapsedNanos", "Duration"]]) {
    const metric = element("div");
    let value = run[key];
    if (key === "elapsedNanos") value = duration(value);
    if (key === "passRate") value += "%";
    metric.append(element("span", label), element("strong", value));
    metrics.append(metric);
  }
  return metrics;
}

function savedRow(run) {
  const row = element("div", null, "saved-row");
  const name = element("div");
  name.append(element("strong", timestamp(run)), element("p", runName(run) + " · " + run.id.slice(0, 8)));
  if (run.ai) name.append(element("p", run.ai.model + " · " + run.ai.requestCount + " requests"));
  const open = element("button", "Open report", "open-run");
  open.setAttribute("aria-label", "Open report for " + runLabel(run));
  open.addEventListener("click", () => openRun(run.id, open));
  if (run.ai) name.append(element("p", coverageText(run)));
  row.append(name, runMetrics(run), open);
  return row;
}

async function openRun(id, button) {
  const request = ++revision;
  lastOpened = button;
  archive.hidden = true;
  inspection.hidden = false;
  byId("back").focus();
  window.scrollTo(0, 0);
  const target = byId("saved-report");
  target.replaceChildren();
  message.textContent = "Loading saved report…";
  try {
    const run = await api("runs/" + encodeURIComponent(id));
    if (request !== revision) return;
    const panel = element("section", null, "panel");
    const header = element("div", null, "saved-head");
    header.append(element("h2", runName(run) + " · " + timestamp(run)), element("code", run.id),
      runMetrics(run));
    if (run.ai) header.append(element("p", coverageText(run)));
    if (run.security) header.append(securityMetrics(run.security));
    if (run.ai) header.append(aiMetrics(run.ai));
    panel.append(header, document.querySelector("#results .headings").cloneNode(true));
    if (run.settings?.custom) {
      const link = element("a", "Open version in Scenario Builder");
      link.href = "#builder/" + suiteKey(run);
      header.append(link);
    }
    run.results.forEach((result, index) => panel.append(testRow(null, result, index)));
    target.append(panel);
    message.textContent = run.results.length ? "" : "No results in this report.";
  } catch (error) {
    if (request === revision) message.textContent = "Could not open report. " + error.message;
  }
}

function resetComparison() {
  revision++;
  comparison.replaceChildren();
  const same = baseline.value === candidate.value;
  const mixed = baseline.selectedOptions[0].dataset.suite !== candidate.selectedOptions[0].dataset.suite;
  byId("compare").disabled = same || mixed;
  byId("swap").disabled = same;
  byId("pair-hint").textContent = baseline.options.length < 2
    ? "Run another test suite on the dashboard to compare two runs."
    : mixed ? "Choose the same suite and custom version for both runs."
    : same ? "Select two different runs." : "The baseline is the reference. The candidate is the run being checked.";
}

function showComparison(data) {
  const totals = element("div", null, "change-counts");
  for (const [key, text] of Object.entries(changes)) {
    totals.append(element("span", text + " · " + data.counts[key], "badge " + key));
  }
  const status = { PASS: "Passed", FAIL: "Assertion failed", ERROR: "Execution error", SKIPPED: "Not executed" };
  comparison.replaceChildren(totals);
  for (const [label, run] of [["Baseline", data.baseline], ["Candidate", data.candidate]]) {
    if (run.ai) {
      comparison.append(element("h3", label + " · " + runName(run)));
      if (run.security) comparison.append(securityMetrics(run.security));
      comparison.append(aiMetrics(run.ai));
    }
  }
  if (!data.scenarios.length) comparison.append(element("p", "No scenarios to compare."));
  for (const item of data.scenarios) {
    const line = element("div", null, "change-row");
    const from = status[item.baselineStatus] ?? "Absent";
    const to = status[item.candidateStatus] ?? "Absent";
    line.append(element("strong", item.testName), element("span", from + " → " + to),
      element("span", changes[item.classification], "badge " + item.classification));
    comparison.append(line);
  }
  if (data.scenarios.some(item => item.involvesError)) {
    comparison.append(element("p", "Execution errors interrupted a test. An improvement to an assertion failure still needs attention."));
  }
}

async function compareRuns(event) {
  event.preventDefault();
  if (baseline.value === candidate.value) return;
  const request = ++revision;
  const params = new URLSearchParams({ baseline: baseline.value, candidate: candidate.value });
  byId("compare").disabled = true;
  comparison.textContent = "Comparing runs…";
  try {
    const data = await api("runs/compare?" + params);
    if (request === revision) showComparison(data);
  } catch (error) {
    if (request === revision) comparison.textContent = "Comparison unavailable. " + error.message;
  } finally {
    if (request === revision) byId("compare").disabled = false;
  }
}

async function loadHistory() {
  const request = ++revision;
  archive.hidden = true;
  inspection.hidden = true;
  message.textContent = "Loading history…";
  try {
    const all = await api("runs?limit=100");
    const suite = byId("suite").value;
    const runs = all.filter(run => !suite || run.suite === suite);
    if (request !== revision) return;
    if (!runs.length) {
      message.textContent = "No saved runs for this selection. Run tests on the dashboard or change the suite filter.";
      return;
    }
    drawTrend(runs);
    byId("saved").replaceChildren(...runs.map(savedRow));
    for (const picker of [baseline, candidate]) {
      picker.replaceChildren(...runs.map(run => {
        const option = new Option(runLabel(run), run.id);
        option.dataset.suite = suiteKey(run);
        return option;
      }));
    }
    const previous = runs.findIndex((run, i) => i > 0 && suiteKey(run) === suiteKey(runs[0]));
    baseline.selectedIndex = previous > 0 ? previous : Math.min(1, runs.length - 1);
    candidate.selectedIndex = 0;
    resetComparison();
    message.textContent = "";
    archive.hidden = false;
  } catch (error) {
    if (request === revision) message.textContent = "History unavailable. " + error.message + " Refresh history to try again.";
  }
}

byId("pair").addEventListener("submit", compareRuns);
byId("pair").addEventListener("change", resetComparison);
byId("swap").addEventListener("click", () => {
  [baseline.value, candidate.value] = [candidate.value, baseline.value];
  resetComparison();
});
byId("suite").addEventListener("change", loadHistory);
byId("refresh").addEventListener("click", loadHistory);
byId("back").addEventListener("click", () => {
  revision++;
  message.textContent = "";
  inspection.hidden = true;
  archive.hidden = false;
  if (byId("compare").disabled && baseline.value !== candidate.value) resetComparison();
  lastOpened.focus();
});
window.addEventListener("hashchange", switchView);
switchView();
