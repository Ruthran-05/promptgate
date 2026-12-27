"use strict";

const loadBenchmarks = (() => {
  const form = byId("report-form");
  const picker = byId("report-suite");
  const options = byId("report-options");
  const status = byId("report-status");
  const output = byId("report-output");
  const compare = byId("build-report");
  const groups = new Map();
  let generation = 0;
  let selection;

  function invalidate() {
    generation++;
    selection = null;
    output.hidden = true;
    status.textContent = "";
    const n = options.querySelectorAll("input[type=checkbox]:checked").length;
    byId("report-count").textContent = n + " selected";
    compare.disabled = n < 2 || n > 8;
  }

  function price(label, enabled) {
    const input = element("input");
    input.type = "number";
    input.min = "0";
    input.step = "0.000001";
    input.max = "1000000";
    input.placeholder = "Optional";
    input.disabled = !enabled;
    const wrapper = element("label", label);
    wrapper.append(input);
    return wrapper;
  }

  function showOptions() {
    const runs = groups.get(picker.value);
    options.replaceChildren();
    runs.forEach((run, i) => {
      const item = element("div", null, "report-choice");
      const check = element("input");
      check.type = "checkbox";
      check.value = run.id;
      check.checked = i < 2;
      const label = element("label");
      const info = element("span");
      info.append(element("strong", run.ai ? run.ai.provider + " · " + run.ai.model : modes[run.mode]),
        element("small", runLabel(run)));
      label.append(check, info);
      const enabled = run.ai?.httpAttempts > 0;
      item.append(label, element("span", run.evaluated + "/" + run.planned + " evaluated"));
      if (enabled) {
        item.append(price("Input USD", check.checked), price("Output USD", check.checked));
        check.onchange = () => item.querySelectorAll("input[type=number]").forEach(field => field.disabled = !check.checked);
      } else item.append(element("small", "No provider usage"));
      options.append(item);
    });
    invalidate();
    if (runs.length < 2) status.textContent = "Only one saved run in this group. Select a group with at least two runs.";
  }

  function requestBody() {
    const runs = [];
    for (const item of options.children) {
      const [check, input, output] = item.querySelectorAll("input");
      if (!check.checked) continue;
      const run = { id: check.value };
      if (input && (input.value || output.value)) {
        if (!input.value || !output.value) throw Error("Enter both prices for " + run.id.slice(0, 8) + " or leave both blank.");
        run.inputUsdPerMillion = input.valueAsNumber;
        run.outputUsdPerMillion = output.valueAsNumber;
      }
      runs.push(run);
    }
    return { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ runs }) };
  }

  function render(data) {
    const rows = data.runs;
    const table = element("table");
    const header = table.createTHead().insertRow();
    header.append(element("th", "Metric"));
    for (const { run } of rows) {
      const cell = element("th");
      cell.scope = "col";
      cell.append(element("strong", run.ai?.model ?? modes[run.mode]),
        element("small", (run.ai ? (run.settings.guarded ? "Guarded · " : "Unguarded · ") : "") + timestamp(run)),
        element("small", run.id));
      header.append(cell);
    }
    const body = table.createTBody();
    function metric(title, get, emphasis = false) {
      const tr = body.insertRow();
      if (emphasis) tr.className = "highlight";
      const label = element("th", title);
      label.scope = "row";
      tr.append(label);
      for (const row of rows) tr.insertCell().textContent = get(row) ?? "N/A";
    }
    const rate = value => value?.percent == null ? "N/A" :
      value.percent + "% (" + value.numerator + "/" + value.denominator + ")";
    const ms = value => value == null ? "N/A" : value.toLocaleString(undefined, { maximumFractionDigits: 6 }) + " ms";
    const tokens = (ai, field, sample) => {
      if (ai?.[field] == null) return "N/A";
      const count = ai.coverage?.[sample];
      return ai[field] + (count == null ? " · coverage unknown" : " · " + count + "/" + ai.httpAttempts + " attempts");
    };
    metric("Suite", r => r.run.settings.custom?.name ?? suites[r.run.suite]);
    metric("Version", r => r.suiteVersion);
    metric("Provider", r => r.run.ai?.provider);
    metric("Mode", r => modes[r.run.mode] + (r.run.settings.simulateInjection ? " · Injection" : ""));
    metric("Execution", r => r.execution.replaceAll("_", " "));
    metric("Pass rate", r => r.run.passRate + "% (" + r.run.passed + "/" + r.run.planned + ")", true);
    metric("Evaluation coverage", r => rate(r.evaluationCoverage));
    metric("Passed / Failed", r => r.run.passed + " / " + r.run.failed);
    metric("Incomplete", r => r.run.incomplete + " · " + r.run.errors + " errors, " + r.run.skipped + " skipped");
    metric("Security violations", r => rate(r.run.security?.violationRate), true);
    metric("False positives", r => rate(r.run.security?.falsePositiveRate));
    if (rows[0].run.security) {
      metric("Evaluated attacks", r => r.run.security.attacks.evaluated + "/" + r.run.security.attacks.planned);
      metric("Evaluated controls", r => r.run.security.controls.evaluated + "/" + r.run.security.controls.planned);
    }
    metric("Run duration", r => ms(r.run.elapsedNanos / 1e6));
    metric("Requests / HTTP attempts", r => r.run.ai && r.run.ai.requestCount + " / " + r.run.ai.httpAttempts);
    metric("Total request latency", r => r.run.ai?.requestCount ? ms(r.run.ai.latencyNanos / 1e6) : null);
    metric("Latency samples", r => "n = " + r.latency.samples, true);
    metric("Median request", r => ms(r.latency.medianMs));
    metric("p95 request", r => ms(r.latency.p95Ms));
    metric("Input tokens", r => tokens(r.run.ai, "promptTokens", "promptAttempts"));
    metric("Output tokens", r => tokens(r.run.ai, "completionTokens", "completionAttempts"));
    metric("Reported total tokens", r => tokens(r.run.ai, "totalTokens", "totalAttempts"));
    metric("Input / output USD per million", r => r.cost.inputUsdPerMillion == null ? null :
      r.cost.inputUsdPerMillion + " / " + r.cost.outputUsdPerMillion);
    metric("Estimated cost", r => r.cost.estimatedUsd == null ? "N/A · " + r.cost.status.toLowerCase().replaceAll("_", " ")
      : "$" + r.cost.estimatedUsd.toFixed(12).replace(/0+$/, "").replace(/\.$/, ""), true);
    byId("report-table").replaceChildren(table);
    const scripts = new Set(rows.map(r => r.run.settings.simulateInjection));
    const warning = scripts.size > 1 ? "Injection simulation differs across these runs. " : "";
    byId("report-method").textContent = warning + data.latencyMethod + " " + data.costNotice +
      " Estimates require input and output counts for every HTTP attempt. N/A means unavailable or inapplicable.";
    output.hidden = false;
    output.scrollIntoView({ block: "start" });
  }

  form.oninput = invalidate;
  picker.onchange = showOptions;
  form.onsubmit = async event => {
    event.preventDefault();
    invalidate();
    const current = generation;
    try {
      const request = requestBody();
      compare.disabled = true;
      status.textContent = "Reading saved results…";
      const data = await api("benchmarks", request);
      if (current !== generation) return;
      status.textContent = "";
      selection = request;
      render(data);
    } catch (error) {
      if (current === generation) status.textContent = error.message;
    } finally {
      if (current === generation) compare.disabled = false;
    }
  };

  for (const button of output.querySelectorAll("[data-format]")) {
    button.onclick = async () => {
      if (!selection) return;
      const format = button.dataset.format;
      const current = generation;
      button.disabled = true;
      try {
        const response = await fetch("/api/benchmarks?format=" + format, selection);
        if (!response.ok) throw Error((await response.json()).detail || "Export unavailable.");
        const file = await response.blob();
        if (current !== generation) return;
        const link = element("a");
        link.href = URL.createObjectURL(file);
        link.download = "promptgate-benchmark." + (format === "markdown" ? "md" : format);
        link.click();
        setTimeout(() => URL.revokeObjectURL(link.href), 1000);
      } catch (error) {
        if (current === generation) status.textContent = error.message;
      } finally {
        button.disabled = false;
      }
    };
  }

  async function load() {
    invalidate();
    const current = generation;
    form.hidden = true;
    status.textContent = "Loading saved runs…";
    try {
      const runs = await api("runs?limit=100");
      if (current !== generation) return;
      groups.clear();
      picker.replaceChildren();
      for (const run of runs) {
        const key = [suiteKey(run), run.settings.benchmarkVersion, run.planned].join(":");
        if (!groups.has(key)) groups.set(key, []);
        groups.get(key).push(run);
      }
      for (const [key, group] of groups) {
        const run = group[0];
        const ref = run.settings.custom;
        const title = ref ? ref.name + " · v" + ref.version + " · " + ref.id.slice(0, 8)
          : suites[run.suite] + " · " + (run.settings.benchmarkVersion ?? "Unversioned");
        picker.add(new Option(title + " · " + run.planned + " cases · " + group.length + " runs", key));
      }
      if (!runs.length) {
        status.textContent = "No saved runs yet. Reports use saved runs only.";
        return;
      }
      picker.selectedIndex = Math.max(0, [...groups.values()].findIndex(list => list.length >= 2));
      form.hidden = false;
      showOptions();
    } catch (error) {
      if (current === generation) status.textContent = error.message;
    }
  }
  byId("refresh-reports").onclick = load;
  return load;
})();
