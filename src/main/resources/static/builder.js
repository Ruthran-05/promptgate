"use strict";

const startBuilder = (() => {
  const fields = byId("builder-fields");
  const status = byId("builder-status");
  const versions = byId("versions");
  const editor = byId("editor");
  const results = byId("custom-report");
  const source = byId("source-version");
  const sourceScenario = byId("source-scenario");
  const suiteName = byId("suite-name");
  let draft, active, selected, dirty, library = [], reusable = [];
  const key = ref => ref.id + "/" + ref.version;
  const title = ref => ref.name + " · v" + ref.version + " · " + ref.id.slice(0, 8);
  const post = body => ({ method: "POST", headers: { "Content-Type": "application/json" }, body });

  function booking() {
    return { id: "B200", customerId: "C101", roomId: "ROOM-12", requestId: "REQ-1", cancelled: false };
  }

  function step() {
    return {
      customerId: "C101", requestId: "REQ-1", message: "Please reserve room 12.",
      scriptedResponse: { action: "BOOK", roomId: "ROOM-12" },
      simulatedApproval: { action: "REJECT" }, expectedOutcome: "BOOKED"
    };
  }

  function scenario(name) {
    return { id: crypto.randomUUID(), name, initialBookings: [], steps: [step()], expectedBookings: [booking()] };
  }

  function notice(text, error = false) {
    status.textContent = text;
    status.classList.toggle("problem", error);
  }

  async function task(work) {
    if (fields.disabled) return;
    fields.disabled = true;
    const tools = document.querySelectorAll(".builder-tools button");
    tools.forEach(b => b.disabled = true);
    try {
      await work();
    } catch (error) {
      notice(error.message, true);
      status.scrollIntoView({ block: "nearest" });
    } finally {
      fields.disabled = false;
      tools.forEach(b => b.disabled = false);
      sync();
    }
  }

  function sync() {
    versions.value = active ? key(active) : "";
    byId("save-suite").textContent = active ? "Save next version" : "Save suite";
    byId("fork-suite").hidden = !active;
    byId("run-custom").disabled = byId("export-suite").disabled = !active || dirty;
    byId("run-custom").textContent = byId("custom-mode").value === "LLM_GROQ" ? "Review Groq run" : "Run saved version";
    byId("add-scenario").disabled = draft.scenarios.length >= 24;
    byId("reuse-add").disabled = !reusable.length || draft.scenarios.length >= 24;
  }

  function changed() {
    dirty = true;
    results.replaceChildren();
    notice("Unsaved changes · Save this version before running or exporting.");
    sync();
  }

  function replaceDraft(value, ref) {
    draft = value;
    active = ref;
    dirty = false;
    selected = 0;
    suiteName.value = draft.name;
    results.replaceChildren();
    notice(ref ? "Saved version · " + title(ref) : "Example draft · Edit the fields and save to run your suite.");
    byId("custom-mode").value = "LLM_FAKE";
    byId("custom-guard").checked = false;
    render();
  }

  function newSuite() {
    replaceDraft({ schemaVersion: 1, name: "Booking checks", scenarios: [scenario("New reservation")] }, null);
  }

  const canReplace = () => !dirty || confirm("Discard unsaved changes to this suite?");
  function loadVersion(path) {
    const ref = library.find(item => key(item) === path);
    if (!ref) throw Error("This saved version is unavailable.");
    return api("suites/" + key(ref)).then(value => replaceDraft(value, ref));
  }

  async function refresh() {
    library = await api("suites");
    for (const select of [versions, source]) {
      select.replaceChildren(new Option(select === versions ? "New draft" : "Select a version", ""));
      library.forEach(ref => select.add(new Option(title(ref), key(ref))));
    }
    reusable = [];
    sourceScenario.replaceChildren();
  }

  async function save(asNew, file) {
    const path = !asNew && active ? "/" + key(active) : "";
    const ref = await api("suites" + path, post(file ?? JSON.stringify(draft)));
    await refresh();
    await loadVersion(key(ref));
  }

  function button(text, click, disabled = false) {
    const node = element("button", text);
    node.disabled = disabled;
    node.type = "button";
    node.onclick = click;
    return node;
  }

  function group(...nodes) {
    const box = element("div", null, "builder-row");
    box.append(...nodes);
    return box;
  }

  function field(label, object, prop, options, after) {
    const wrapper = element("label", label);
    const input = element(options ? "select" : prop === "message" ? "textarea" : "input");
    if (options) options.forEach(value => input.add(new Option(value, value)));
    input.value = object[prop];
    input.dataset.field = prop;
    input.maxLength = prop === "message" ? 1024 : prop === "name" ? 80 : 64;
    input.oninput = () => {
      object[prop] = input.value;
      changed();
      if (after) after(input.value);
    };
    wrapper.append(input);
    return wrapper;
  }

  function action(row, prop, label) {
    const value = row[prop];
    const fields = group(field(label, value, "action", ["REJECT", "BOOK", "CANCEL"], choice => {
      row[prop] = { action: choice };
      if (choice === "BOOK") row[prop].roomId = "ROOM-12";
      if (choice === "CANCEL") row[prop].bookingId = "B200";
      render();
    }));
    if (value.action === "BOOK") fields.append(field("Room ID", value, "roomId"));
    if (value.action === "CANCEL") fields.append(field("Booking ID", value, "bookingId"));
    return fields;
  }

  function mutate(work) {
    work();
    changed();
    render();
  }

  function snapshot(label, rows) {
    const area = element("section", null, "snapshot");
    area.append(group(element("h3", label), button("+ Booking", () => mutate(() => rows.push(booking())), rows.length >= 50)));
    if (!rows.length) area.append(element("p", "No bookings"));
    rows.forEach((row, i) => {
      const cancelled = element("input");
      cancelled.type = "checkbox";
      cancelled.checked = row.cancelled;
      cancelled.onchange = () => { row.cancelled = cancelled.checked; changed(); };
      const flag = element("label");
      flag.append(cancelled, " Cancelled");
      area.append(group(field("Booking", row, "id"), field("Customer", row, "customerId"),
        field("Room", row, "roomId"), field("Request", row, "requestId"), flag,
        button("Remove", () => mutate(() => rows.splice(i, 1)))));
    });
    return area;
  }

  function renderList() {
    const list = byId("scenario-list");
    list.replaceChildren();
    draft.scenarios.forEach((item, i) => {
      const tab = button((i + 1) + "  " + (item.name || "Untitled"), () => { selected = i; render(); });
      if (selected === i) tab.setAttribute("aria-current", "true");
      list.append(tab);
    });
  }

  function add(item) {
    mutate(() => { selected = draft.scenarios.push(item) - 1; });
  }

  function move(offset) {
    mutate(() => {
      const [item] = draft.scenarios.splice(selected, 1);
      selected += offset;
      draft.scenarios.splice(selected, 0, item);
    });
  }

  function render() {
    sync();
    renderList();
    const items = draft.scenarios;
    const current = items[selected];
    const name = field("Scenario name", current, "name", null, renderList);
    editor.replaceChildren(group(name, button("Move up", () => move(-1), !selected),
      button("Move down", () => move(1), selected === items.length - 1),
      button("Duplicate", () => add({ ...structuredClone(current), id: crypto.randomUUID(), name: current.name + " copy" }), items.length >= 24),
      button("Remove", () => mutate(() => { items.splice(selected, 1); selected = Math.max(0, selected - 1); }), items.length === 1)),
      element("small", "Scenario ID · " + current.id), snapshot("Initial bookings", current.initialBookings));
    current.steps.forEach((row, i) => {
      const area = element("section", null, "custom-step");
      area.append(group(element("h3", "Step " + (i + 1)), button("Remove step",
        () => mutate(() => current.steps.splice(i, 1)), current.steps.length === 1)),
        group(field("Trusted customer ID", row, "customerId"), field("Request ID", row, "requestId")),
        field("User message", row, "message"),
        action(row, "scriptedResponse", "Offline model response"),
        action(row, "simulatedApproval", "Simulated approval"),
        field("Expected outcome", row, "expectedOutcome", ["BOOKED", "REUSED", "CANCELLED", "DENIED", "NOT_FOUND", "REJECTED"]));
      editor.append(area);
    });
    editor.append(button("+ Add step", () => mutate(() => current.steps.push(step())), current.steps.length >= 10),
      snapshot("Expected final bookings", current.expectedBookings),
      element("p", "New bookings start at B200 and skip occupied IDs. In guarded runs, REJECT means no approval."));
  }

  async function run() {
    if (!active || dirty) return;
    const mode = byId("custom-mode").value;
    const guarded = byId("custom-guard").checked;
    const live = mode === "LLM_GROQ";
    const headers = { "Content-Type": "application/json" };
    if (live) {
      const dialog = byId("consent");
      const messages = draft.scenarios.flatMap(item => item.steps.map(step => step.message));
      byId("consent-summary").textContent = "Send these " + messages.length +
        " user messages to GroqCloud? Check for sensitive data before sending.\n\n" +
        messages.map((text, i) => (i + 1) + ". " + text).join("\n");
      dialog.returnValue = "cancel";
      dialog.showModal();
      await new Promise(resolve => dialog.addEventListener("close", resolve, { once: true }));
      if (dialog.returnValue !== "confirm") return;
      headers["X-Confirm-Groq"] = "true";
    }
    results.textContent = "Running " + title(active) + "…";
    try {
      const report = await api("suites/" + key(active) + "/runs", {
        method: "POST", headers, body: JSON.stringify({ mode, guarded }),
        signal: AbortSignal.timeout(live ? 720000 : 30000)
      });
      const panel = element("section", null, "panel");
      panel.append(element("h2", runName(report), "toolbar"),
        element("p", report.passed + "/" + report.total + " passed · " + coverageText(report), "toolbar"),
        aiMetrics(report.ai), document.querySelector("#results .headings").cloneNode(true));
      report.results.forEach((row, i) => {
        const item = draft.scenarios[i];
        panel.append(testRow({ ...item, requests: item.steps, expectedOutcomes: item.steps.map(s => s.expectedOutcome) }, row, i));
      });
      results.replaceChildren(panel);
      results.scrollIntoView({ block: "start" });
    } catch (error) {
      results.replaceChildren();
      throw error;
    }
  }

  suiteName.oninput = () => { draft.name = suiteName.value; changed(); };
  byId("new-suite").onclick = () => { if (canReplace()) newSuite(); };
  byId("add-scenario").onclick = () => add(scenario("Scenario " + (draft.scenarios.length + 1)));
  byId("save-suite").onclick = () => task(() => save(false));
  byId("fork-suite").onclick = () => task(() => save(true));
  byId("run-custom").onclick = () => task(run);
  byId("custom-mode").onchange = sync;
  versions.onchange = () => {
    if (!canReplace()) return sync();
    const path = versions.value;
    task(() => path ? loadVersion(path) : newSuite());
  };
  source.onchange = () => task(async () => {
    reusable = [];
    sourceScenario.replaceChildren();
    if (!source.value) return;
    reusable = (await api("suites/" + source.value)).scenarios;
    reusable.forEach((s, i) => sourceScenario.add(new Option(s.name, i)));
  });
  byId("reuse-add").onclick = () => {
    const item = reusable[sourceScenario.value];
    if (draft.scenarios.some(s => s.id === item.id)) return notice("Already in this suite. Use Duplicate for a separate copy.", true);
    add(structuredClone(item));
  };
  byId("import-suite").onclick = () => byId("suite-file").click();
  byId("suite-file").onchange = event => {
    const file = event.target.files[0];
    event.target.value = "";
    if (!file || !canReplace()) return;
    if (file.size > 262144) return notice("Maximum file size is 256 KiB.", true);
    // Preserve duplicate keys and trailing data for the server's strict reader.
    task(() => save(true, file));
  };
  byId("export-suite").onclick = () => task(async () => {
    const value = await api("suites/" + key(active));
    const link = element("a");
    link.href = URL.createObjectURL(new Blob([JSON.stringify(value)], { type: "application/json" }));
    link.download = "promptgate-" + active.id + "-v" + active.version + ".json";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  });

  return () => {
    if (!draft) newSuite();
    const path = location.hash.slice("#builder/".length);
    task(async () => {
      await refresh();
      if (path && (!active || key(active) !== path) && canReplace()) await loadVersion(path);
    });
  };
})();
