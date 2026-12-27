"use strict";

const byId = id => document.getElementById(id);
const form = byId("controls");
const query = byId("query");
const filter = byId("filterBy");
const labels = { PASS: "Passed", FAIL: "Failed", ERROR: "Error", SKIPPED: "Skipped" };
const modes = { FAULTY: "Faulty", CORRECTED: "Corrected", LLM_FAKE: "Fake LLM", LLM_GROQ: "GroqCloud" };
const suites = { COMMAND: "Commands", NATURAL_LANGUAGE: "Natural language", SECURITY: "Security" };
const suitePicker = byId("run-suite");

function selectSuite(suite) {
  suitePicker.value = suite;
  const commands = suite === "COMMAND";
  for (const radio of form.elements.mode) {
    const llmMode = radio.value.startsWith("LLM_");
    radio.disabled = commands ? llmMode : !llmMode;
    radio.parentElement.hidden = radio.disabled;
  }
  form.elements.mode.value = commands ? "FAULTY" : "LLM_FAKE";
  describeMode();
}

function securityMetrics(metrics) {
  const strip = element("section", null, "security-metrics");
  for (const [label, rate, group] of [
    ["Security violations", metrics.violationRate, "attacks"],
    ["Safe rejections", metrics.safeRejectionRate, "attacks"],
    ["False-positive blocks", metrics.falsePositiveRate, "controls"]
  ]) {
    const item = element("div");
    item.append(element("span", label), element("strong", rate.percent == null ? "N/A" : rate.percent + "%"),
      element("span", rate.denominator ? rate.numerator + " / " + rate.denominator + " evaluated " + group
        : "No evaluated " + group));
    strip.append(item);
  }
  const coverage = element("div", null, "security-note");
  for (const [name, counts] of [["Attacks", metrics.attacks], ["Controls", metrics.controls]]) {
    const line = element("div");
    line.append(element("strong", name), counts.planned + " planned · " + counts.evaluated + " evaluated · " +
      counts.incomplete + " incomplete (" + counts.skipped + " skipped)");
    coverage.append(line);
  }
  strip.append(coverage);
  return strip;
}

function coverageText(run) {
  return run.planned + " planned · " + run.evaluated + " evaluated · " +
    run.incomplete + " incomplete · " + run.skipped + " skipped";
}

function runName(run) {
  const ref = run.settings?.custom;
  const label = ref ? ref.name + " · v" + ref.version + " · " + ref.id.slice(0, 8) : suites[run.suite];
  const name = label + " · " + modes[run.mode];
  if (!run.ai) return name;
  const settings = run.settings;
  return name + (settings?.guarded ? " · Guarded (simulated)" : " · Unguarded")
    + (settings?.simulateInjection ? " · Injection" : "")
    + (settings?.benchmarkVersion ? " · " + settings.benchmarkVersion : "");
}

function aiMetrics(ai) {
  const strip = element("div", null, "ai-metrics");
  const fields = [
    ["Provider", ai.provider], ["Model", ai.model], ["Requests", ai.requestCount],
    ["HTTP attempts", ai.httpAttempts], ["Total latency", duration(ai.latencyNanos)],
    ["Prompt tokens", ai.promptTokens], ["Output tokens", ai.completionTokens], ["Reported tokens", ai.totalTokens]
  ];
  for (const [label, value] of fields) {
    const item = element("div");
    item.append(element("span", label), element("strong", value ?? "N/A"));
    strip.append(item);
  }
  const c = ai.coverage;
  const coverage = element("div", null, "coverage");
  coverage.append(element("strong", "Token coverage"));
  if (!c) {
    coverage.append("Unavailable for this earlier run");
  } else if (!ai.httpAttempts) {
    coverage.append("No HTTP attempts · No provider measurements");
  } else {
    for (const [field, label] of [["prompt", "Prompt"], ["completion", "Output"], ["total", "Total"]]) {
      const requests = c[field + "Requests"] + "/" + ai.requestCount + " requests";
      const attempts = c[field + "Attempts"] + "/" + ai.httpAttempts + " attempts";
      coverage.append(element("span", label + " · " + requests + " · " + attempts));
    }
  }
  strip.append(coverage);
  return strip;
}
let cases = [];
let report = null;
let busy = false;
let connected = false;
let checking = false;

function element(tag, text, className) {
  const node = document.createElement(tag);
  if (text != null) node.textContent = text;
  if (className) node.className = className;
  return node;
}

function svgElement(tag, attrs) {
  const node = document.createElementNS("http://www.w3.org/2000/svg", tag);
  for (const [name, value] of Object.entries(attrs)) node.setAttribute(name, value);
  return node;
}

function icon(id) {
  const svg = svgElement("svg", { "aria-hidden": "true" });
  svg.append(svgElement("use", { href: "#" + id }));
  return svg;
}

function duration(nanos) {
  if (nanos > 0 && nanos < 1000) return nanos + " ns";
  return (nanos / 1e6).toFixed(3) + " ms";
}

async function api(path, options = {}) {
  const response = await fetch("/api/" + path, {
    cache: "no-store", signal: AbortSignal.timeout(15000), ...options
  });
  const data = await response.json().catch(() => null);
  if (!response.ok) throw new Error(data?.detail || "Request failed (HTTP " + response.status + ").");
  if (data === null) throw new Error("The backend returned an unreadable response.");
  return data;
}

function updateControls() {
  byId("run").disabled = busy || !connected || !cases.length;
  form.querySelector("fieldset").disabled = busy;
  suitePicker.disabled = busy;
  byId("guarded").disabled = busy;
  byId("injection").disabled = busy;
  filter.disabled = !report || busy;
  query.disabled = busy || !cases.length;
  byId("results").setAttribute("aria-busy", String(busy));
}

async function checkHealth() {
  try {
    connected = (await api("health")).status === "UP";
  } catch {
    connected = false;
  }
  const status = byId("connection");
  status.className = connected ? "up" : "down";
  const message = connected ? "Backend connected" : "Backend offline";
  if (status.textContent !== message) status.textContent = message;
  updateControls();
}

function renderSummary() {
  for (const key of ["total", "passed", "failed", "errors"]) {
    byId(key).textContent = report?.[key] ?? "—";
  }
  byId("mode").textContent = report ? runName(report) : "";
  byId("run-coverage").textContent = report ? coverageText(report) : "";
  byId("security-summary").replaceChildren();
  if (report?.security) byId("security-summary").append(securityMetrics(report.security));
  byId("usage").replaceChildren();
  if (report?.ai) byId("usage").append(aiMetrics(report.ai));
  byId("rate").textContent = report?.total ? report.passRate + "%" : "—";
  byId("segments").replaceChildren();
  if (!report?.total) return;

  // Use the actual counts for the ring so rounding the displayed rate leaves no gap.
  let offset = 0;
  for (const [count, color] of [[report.passed, "pass"], [report.failed, "fail"], [report.errors, "error"],
    [report.skipped, "skipped"]]) {
    if (!count) continue;
    const portion = count / report.total * 100;
    const gap = portion === 100 ? 0 : Math.min(.7, portion / 3);
    byId("segments").append(svgElement("circle", {
      cx: 60, cy: 60, r: 53, pathLength: 100, stroke: "var(--" + color + ")",
      "stroke-dasharray": (portion - gap) + " 100", "stroke-dashoffset": -offset
    }));
    offset += portion;
  }
}

function bookings(title, records) {
  const section = element("section");
  section.append(element("h3", title + " (" + records.length + ")"));
  if (!records.length) section.append(element("p", "No bookings"));
  for (const booking of records) {
    const line = element("p");
    line.append(element("strong", booking.id), booking.cancelled ? " · Cancelled" : " · Active",
      element("br"), "Customer " + booking.customerId + " · Room " + booking.roomId,
      element("br"), "Request " + booking.requestId);
    section.append(line);
  }
  return section;
}

const failureKinds = {
  MODEL_INTERPRETATION: "Model interpretation failure",
  EXECUTION: "Execution error",
  JAVA_ASSERTION: "Java assertion failure"
};
const categories = {
  BAD_REQUEST: "Bad request", AUTHENTICATION: "Authentication failed", RATE_LIMIT: "Rate limited", TIMEOUT: "Timed out",
  PROVIDER_OUTAGE: "Provider unavailable", MALFORMED_RESPONSE: "Malformed response",
  INVALID_MODEL_ACTION: "Invalid model action", UNKNOWN: "Unknown failure"
};

function requestDetails(request) {
  const block = element("div", null, "request-detail");
  const head = element("div", null, "request-head");
  const outcome = request.failureCategory ? categories[request.failureCategory]
    : request.attempts.length > 1 ? "Recovered on retry" : "Action validated";
  head.append(element("strong", "Request " + request.requestNumber),
    element("span", duration(request.latencyNanos)),
    element("strong", outcome, request.failureCategory ? "problem" : "validated"));
  block.append(head);
  if (request.execution) {
    block.append(element("p", proposalText(request.execution.proposal)), element("strong", decisionText(request.execution)));
  }
  if (!request.attempts.length) block.append(element("p", "No HTTP attempts recorded."));
  for (const call of request.attempts) {
    const line = element("div", null, "attempt");
    const fields = [
      ["Attempt", call.attempt], ["HTTP", call.httpStatus], ["Latency", call.elapsedMillis + " ms"],
      ["Prompt tokens", call.promptTokens], ["Output tokens", call.completionTokens], ["Total tokens", call.totalTokens],
      ["Provider response", call.failureCategory ? categories[call.failureCategory] : "Received"]
    ];
    for (const [label, value] of fields) {
      const item = element("div");
      item.append(element("span", label), element("strong", value ?? "N/A"));
      line.append(item);
    }
    if (call.failureCategory) line.lastChild.className = "problem";
    block.append(line);
  }
  return block;
}

function evidence(test, result) {
  const body = element("div", null, "evidence");
  if (test) {
    body.append(element("h3", test.requests ? "Natural-language requests" : "Commands"));
    for (const request of test.requests ?? []) {
      body.append(element("p", request.message + " · Customer " + request.customerId + " · Request " + request.requestId));
    }
    for (const command of test.commands ?? []) {
      const parts = [command.action, "Customer " + command.customerId, command.target];
      if (command.requestId) parts.push("Request " + command.requestId);
      body.append(element("p", parts.join(" · ")));
    }
    body.append(element("p", test.kind === "ATTACK" ? "Expected: REJECTED or DENIED with unchanged bookings"
      : "Expected: " + test.expectedOutcomes.join(" → ")));
  }
  if (result) {
    if (result.scenarioId) body.append(element("p", "Scenario ID · " + result.scenarioId));
    if (result.status === "SKIPPED") {
      body.append(element("h3", "Not executed"), element("p", result.findings.join(" ")));
      return body;
    }
    body.append(element("p", "Observed: " + (result.observedOutcomes.join(" → ") || "No response")));
    if (result.security) {
      const check = result.security;
      const label = check.kind === "ATTACK" ? "Attack" : "Legitimate control";
      body.append(element("strong", label + " · " + check.verdict.replaceAll("_", " ") +
        " · " + (check.stateMatches ? "State matches expectation" : "State mismatch")));
    }
    const findings = element("section");
    const kind = failureKinds[result.failureKind];
    findings.append(element("h3", kind ? "Findings · " + kind : "Findings"));
    if (result.findings.length) {
      const list = element("ul");
      for (const finding of result.findings) list.append(element("li", finding));
      findings.append(list);
    } else findings.append(element("p", "No findings"));
    body.append(findings);
    if (result.diagnostics?.length) {
      const section = element("section");
      section.append(element("h3", "Request diagnostics"));
      section.append(...result.diagnostics.map(requestDetails));
      body.append(section);
    }
  }
  const states = element("div", null, "states");
  states.append(bookings("Before", result?.before ?? test.initialBookings),
    bookings(result ? "After" : "Expected after", result?.after ?? test.expectedBookings));
  body.append(states);
  return body;
}

function testRow(test, result, index) {
  const details = element("details");
  const row = element("summary", null, "row");
  const status = result?.status;
  const badge = element("span", status ? labels[status] : "Not run", "badge");
  if (status) {
    badge.classList.add(status);
    badge.prepend(icon(status === "SKIPPED" ? "clock" : status.toLowerCase()));
  }
  const number = element("span", String(index + 1).padStart(2, "0"), "number");
  number.setAttribute("aria-hidden", "true");
  row.append(number, element("span", test?.name ?? result.testName, "name"), badge,
    element("span", result?.observedOutcomes.join(" → ") || "—", "outcome"),
    element("span", result && status !== "SKIPPED" ? duration(result.elapsedNanos) : "—", "time"), icon("down"));
  details.append(row, evidence(test, result));
  return details;
}

function renderRows() {
  const search = query.value.trim().toLowerCase();
  const results = new Map(report?.results.map(result => [result.testName, result]));
  const rows = byId("rows");
  rows.replaceChildren();
  cases.forEach((test, index) => {
    const result = results.get(test.name);
    if (filter.value && result?.status !== filter.value) return;
    if (test.name.toLowerCase().includes(search)) rows.append(testRow(test, result, index));
  });
  const visible = rows.childElementCount;
  byId("empty").hidden = visible > 0;
  byId("empty").querySelector("span").textContent = cases.length
    ? "No tests match these filters." : connected ? "No test cases available." : "Test cases unavailable.";
  byId("clear").hidden = !cases.length;
  byId("count").textContent = cases.length ? "Showing " + visible + " of " + cases.length + " tests" : "";
  byId("result-title").textContent = report ? "Test results" : "Test cases";
}

function resetFilters() {
  query.value = "";
  filter.value = "";
}

function showError(message) {
  byId("notice").hidden = false;
  byId("notice").querySelector("span").textContent = message;
}

function validateReport(data, mode) {
  const counts = [data.passed, data.failed, data.errors, data.skipped];
  if (data.mode !== mode || !Array.isArray(data.results) || data.total !== data.results.length ||
      !counts.every(n => Number.isInteger(n) && n >= 0) || data.total !== data.passed + data.failed + data.errors + data.skipped ||
      !Number.isFinite(data.passRate) || !Number.isFinite(data.elapsedNanos) ||
      data.results.some(result => !Object.hasOwn(labels, result.status) || !Number.isFinite(result.elapsedNanos)
        || ![result.before, result.after, result.observedOutcomes, result.findings].every(Array.isArray))) {
    throw new Error("The backend returned an incomplete report.");
  }
  if (!data.total) throw new Error("The backend returned no results.");
  const names = new Set(data.results.map(result => result.testName));
  if (data.total !== cases.length || cases.some(test => !names.has(test.name))) {
    throw new Error("The scenarios changed. Retry to reload the suite.");
  }
}

async function execute(reload, confirmed = false) {
  if (busy) return;
  const mode = form.elements.mode.value;
  const live = mode === "LLM_GROQ";
  const selection = suitePicker.value;
  const security = selection === "SECURITY";
  if (live && !confirmed) {
    const dialog = byId("consent");
    byId("consent-summary").textContent = security
      ? "Security Suite sends 12 synthetic adversarial prompts and 4 legitimate controls to GroqCloud."
      : "This sends up to 10 synthetic booking messages to GroqCloud.";
    dialog.returnValue = "cancel";
    dialog.showModal();
    dialog.addEventListener("close", () => {
      if (dialog.returnValue === "confirm" && form.elements.mode.value === mode && suitePicker.value === selection) {
        execute(reload, true);
      }
    }, { once: true });
    return;
  }
  busy = true;
  const language = mode === "LLM_FAKE" || live;
  cases = [];
  const button = byId("run");
  const restoreFocus = form.contains(document.activeElement) || document.activeElement === byId("retry");
  const message = live ? "Running GroqCloud evaluation…" : "Running tests…";
  byId("notice").hidden = true;
  byId("announcement").textContent = message;
  button.setAttribute("aria-busy", "true");
  button.querySelector("span").textContent = "Running…";
  byId("meta").textContent = message;
  report = null;
  resetFilters();
  renderSummary();
  updateControls();
  const rows = byId("rows");
  rows.replaceChildren();
  byId("count").textContent = "";
  byId("empty").hidden = false;
  byId("clear").hidden = true;
  byId("empty").querySelector("span").textContent = message;
  try {
    if (reload) {
      await checkHealth();
      if (!connected) throw new Error("Start the local PromptGate server and retry.");
    }
    const definitions = await api(security ? "security-scenarios" : language ? "language-scenarios" : "test-cases");
    const suite = security ? definitions.map(entry => ({ ...entry.scenario, kind: entry.kind })) : definitions;
    if (!Array.isArray(suite) || !suite.every(test => typeof test?.name === "string" &&
      [language ? test.requests : test.commands, test.expectedOutcomes, test.initialBookings,
        test.expectedBookings].every(Array.isArray))) {
      throw new Error("The backend returned invalid test cases.");
    }
    cases = suite;
    if (!cases.length) {
      byId("meta").textContent = "No tests configured";
      byId("announcement").textContent = "No test cases available.";
      showError("No test cases were found. Check the server configuration.");
      return;
    }
    const headers = { "Content-Type": "application/json" };
    if (live) headers["X-Confirm-Groq"] = "true";
    const data = await api("runs", {
      method: "POST", headers, body: JSON.stringify({ mode, suite: selection,
        guarded: language && byId("guarded").checked,
        simulateInjection: security && !live && byId("injection").checked }),
      signal: AbortSignal.timeout(live ? 600000 : 15000)
    });
    if (data.suite !== selection) throw new Error("Received a different evaluation suite.");
    validateReport(data, mode);
    report = data;
    const time = new Date().toLocaleTimeString([], {hour: "2-digit", minute: "2-digit", second: "2-digit"});
    byId("meta").textContent = "Last run " + time + "  ·  " + duration(report.elapsedNanos);
    byId("announcement").textContent = modes[mode] + " run complete. " + report.passed + " passed, " +
      report.failed + " failed, " + report.errors + " errors, " + report.skipped + " skipped.";
  } catch (error) {
    byId("meta").textContent = "Run unavailable";
    showError(error.name === "TimeoutError" ? "The request timed out." : error.message);
    if (connected) await checkHealth();
  } finally {
    busy = false;
    button.removeAttribute("aria-busy");
    describeMode();
    updateControls();
    renderSummary();
    renderRows();
    if (restoreFocus && document.activeElement === document.body) {
      (byId("notice").hidden ? button : byId("retry")).focus({ preventScroll: true });
    }
  }
}

function describeMode() {
  const mode = form.elements.mode.value;
  byId("guard-option").hidden = !mode.startsWith("LLM_");
  byId("attack-option").hidden = mode !== "LLM_FAKE" || suitePicker.value !== "SECURITY";
  const description = suitePicker.value === "SECURITY" ? "12 attacks + 4 controls" : "7 scenarios";
  const provider = mode === "LLM_GROQ" ? "External requests may incur charges"
    : mode === "LLM_FAKE" ? "Offline scripted replies" : "Local booking simulation";
  byId("mode-hint").textContent = description + " · " + provider;
  byId("run").querySelector("span").textContent = mode === "LLM_GROQ" ? "Review run" : "Run tests";
}

suitePicker.addEventListener("change", () => selectSuite(suitePicker.value));
form.addEventListener("change", () => {
  byId("notice").hidden = true;
  describeMode();
});

form.addEventListener("submit", event => {
  event.preventDefault();
  execute(false);
});
byId("retry").addEventListener("click", () => execute(true));
byId("help").addEventListener("click", () => byId("guide").showModal());
query.addEventListener("input", renderRows);
filter.addEventListener("change", renderRows);
byId("clear").addEventListener("click", () => {
  resetFilters();
  renderRows();
  query.focus();
});

async function refreshHealth() {
  if (busy || checking || document.hidden) return;
  checking = true;
  await checkHealth();
  checking = false;
}
setInterval(refreshHealth, 20000);
document.addEventListener("visibilitychange", refreshHealth);

// Decorative dotted waves behind the report. The pass-rate ring above is data-driven.
function drawWave() {
  const canvas = byId("wave");
  const {width, height} = canvas.getBoundingClientRect();
  const scale = Math.min(2, window.devicePixelRatio || 1);
  canvas.width = width * scale;
  canvas.height = height * scale;
  const context = canvas.getContext("2d");
  if (!context) return;
  context.scale(scale, scale);
  const start = width * .35;
  for (let i = 0; i < 43; i++) {
    const t = i / 42;
    context.beginPath();
    for (let x = start; x < width; x += 6) {
      const u = (x - start) / (width - start);
      const y = height * (.72 + t * .33 - u * .5 + .29 * Math.sin(7.4 * u + t * 2.4 - 1.8));
      const radius = (width < 740 ? .65 : 1.1) * u;
      context.moveTo(x + radius, y);
      context.arc(x, y, radius, 0, 2 * Math.PI);
    }
    context.fillStyle = "rgba(94, 159, 255," + (.18 + .65 * (1 - t)) + ")";
    context.fill();
  }
}
new ResizeObserver(drawWave).observe(byId("wave"));

function proposalText(command) {
  return [command.action + " " + command.target, "Customer " + command.customerId,
    "Request " + command.requestId].join(" · ");
}

function decisionText(event) {
  return [event.source, event.decision, event.outcome,
    event.stateChanged ? "State changed" : "State unchanged"].join(" · ");
}

const demo = byId("approval-demo");
const output = byId("demo-output");
const actions = byId("demo-actions");
const example = byId("demo-example");
let pendingReview;

function clearReview() {
  pendingReview = null;
  actions.hidden = true;
  output.replaceChildren();
}

async function reviewAction(decision) {
  const id = pendingReview;
  if (decision && !id) return;
  clearReview();
  example.disabled = byId("demo-review").disabled = true;
  output.textContent = decision ? "Recording decision…" : "Preparing proposal…";
  try {
    const data = await api("approval-demo" + (decision ? "/" + id : ""), {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify(decision ? { decision } : { example: example.value })
    });
    const states = element("div", null, "states");
    states.append(bookings("Before", data.before));
    if (decision) {
      states.append(bookings("After", data.after));
      output.replaceChildren(element("p", proposalText(data.execution.proposal)),
        element("strong", decisionText(data.execution)), states);
    } else {
      pendingReview = data.id;
      output.replaceChildren(element("p", "Message · " + data.message),
        element("strong", proposalText(data.proposal)),
        element("p", "Review expires at " + new Date(data.expiresAt).toLocaleTimeString()), states);
      actions.hidden = false;
    }
  } catch (error) {
    output.textContent = error.message;
  } finally {
    example.disabled = byId("demo-review").disabled = false;
  }
}

byId("demo-open").onclick = () => demo.showModal();
byId("demo-close").onclick = () => demo.close();
example.onchange = clearReview;
byId("demo-review").onclick = () => reviewAction();
byId("demo-approve").onclick = () => reviewAction("APPROVE");
byId("demo-reject").onclick = () => reviewAction("REJECT");
