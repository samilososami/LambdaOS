(() => {
  "use strict";

  const $ = (id) => document.getElementById(id);
  const output = $("output");
  const input = $("command");
  const prompt = $("prompt");
  const usbButton = $("usbConnect");
  const usbDisconnect = $("usbDisconnect");
  const usbState = $("usbState");
  const deviceLine = $("deviceLine");
  const hostsBox = $("hosts");
  const dot = $("dot");
  const editor = $("editor");
  const editorText = $("editorText");
  const editorStatus = $("editorStatus");
  const DEFAULT_DIR = "/sdcard/DuckyScript";
  const DEFAULT_SCRIPT = "LambduckyScript.txt";
  const BANNER = String.raw`
        /\
       /  \__________       LambdaOS
      / /\          \      ─────────
     / /  \          \     lambda-cli
    /_/    \__________\    ADB bridge to Lambda Core
`;
  const COMMANDS = [
    "bluetooth.badble", "status", "select", "connect", "disconnect",
    "editor", "clear", "help", "exit", "--host", "--payload", "--keys-interval",
  ];

  // Keep the raw ADB shell inside this closure. The page only exposes
  // Core RPC plus the narrow file operations the editor needs.
  const rawAdb = window.LexAdb;
  if (rawAdb) {
    const allowedPath = (path) => typeof path === "string" &&
      (path === DEFAULT_DIR || path.startsWith(DEFAULT_DIR + "/"));
    window.LexAdb = {
      supported: rawAdb.supported,
      connect: rawAdb.connect,
      close: rawAdb.close,
      deviceName: rawAdb.deviceName,
      core: rawAdb.core,
      readFile: (path) => {
        if (!allowedPath(path)) throw new Error("path outside " + DEFAULT_DIR);
        return rawAdb.shell("cat " + shellQuote(path));
      },
      listFiles: (directory) => {
        if (!allowedPath(directory)) throw new Error("path outside " + DEFAULT_DIR);
        return rawAdb.shell("ls -1 " + shellQuote(directory) + " 2>/dev/null");
      },
      writeFile: (path, text) => {
        if (!allowedPath(path) || !path.endsWith(".txt")) throw new Error("invalid save path");
        const encoded = bytesToBase64(new TextEncoder().encode(text));
        return rawAdb.shell("printf %s " + shellQuote(encoded) + " | base64 -d > " + shellQuote(path));
      },
    };
  }

  const state = {
    device: null,
    devices: [],
    selected: new Set(JSON.parse(localStorage.getItem("lambda-cli-selected") || "[]")),
    editorHosts: [],
    history: JSON.parse(localStorage.getItem("lambda-cli-history") || "[]"),
    historyIndex: 0,
    files: [],
  };

  function print(text = "", cls = "") {
    const span = document.createElement("span");
    span.className = cls;
    span.textContent = text + "\n";
    output.appendChild(span);
    output.scrollTop = output.scrollHeight;
  }

  function printBanner() {
    print(BANNER, "dim");
    print("WebUSB terminal · commands are sent to Lambda Core on your own phone.", "dim");
    print("Type help. No account, no backend, no shell passthrough.\n", "dim");
  }

  function fail(message) {
    print("error: " + message, "error");
  }

  function saveSelected() {
    localStorage.setItem("lambda-cli-selected", JSON.stringify([...state.selected]));
  }

  function saveHistory(line) {
    if (!line.trim()) return;
    const history = state.history;
    if (history[history.length - 1] !== line) history.push(line);
    if (history.length > 200) history.shift();
    localStorage.setItem("lambda-cli-history", JSON.stringify(history));
    state.historyIndex = history.length;
  }

  function supported() {
    return window.LexAdb && window.LexAdb.supported();
  }

  function updateUsb() {
    const connected = Boolean(state.device);
    usbState.textContent = connected ? "USB connected" : "USB not connected";
    usbDisconnect.hidden = !connected;
    usbButton.disabled = connected;
    deviceLine.textContent = connected
      ? (window.LexAdb.deviceName() || "Android device") + " · authenticated ADB"
      : "Connect the S10 with USB debugging enabled.";
    dot.classList.toggle("on", connected);
    input.disabled = false;
    $("quickStatus").disabled = !connected;
    $("terminalDevice").textContent = connected ? (window.LexAdb.deviceName() || "device") : "no device";
    if (!connected) {
      state.devices = [];
      renderHosts();
    }
  }

  async function connectUsb() {
    if (!supported()) {
      $("supportNote").hidden = false;
      fail("WebUSB is unavailable. Use Chrome or Edge over HTTPS.");
      return;
    }
    usbButton.disabled = true;
    usbState.textContent = "waiting for device…";
    try {
      await window.LexAdb.connect();
      state.device = true;
      updateUsb();
      print("USB connected. Authorizing and reading Lambda Core…", "dim");
      await status();
      await listFiles();
      input.focus();
    } catch (error) {
      state.device = null;
      updateUsb();
      fail(error && error.message ? error.message : String(error));
    }
  }

  async function disconnectUsb() {
    try { await window.LexAdb.close(); } catch (_) {}
    state.device = null;
    updateUsb();
    print("USB disconnected.", "dim");
  }

  async function core(method, args = {}) {
    if (!state.device) throw new Error("Connect USB first.");
    if (!window.LexAdb) throw new Error("WebUSB ADB client is unavailable.");
    const reply = await window.LexAdb.core(method, args);
    if (!reply || reply.ok === false) {
      throw new Error((reply && (reply.detail || reply.error)) || "Core request failed");
    }
    return reply;
  }

  function shellQuote(value) {
    return "'" + String(value).replace(/'/g, "'\\''") + "'";
  }

  function findHosts(names) {
    const found = [];
    for (const wanted of names) {
      const matches = state.devices.filter((device) =>
        wanted.toLowerCase() === (device.name || "").toLowerCase() ||
        wanted.toLowerCase() === (device.address || "").toLowerCase());
      if (!matches.length) throw new Error("host not paired: " + wanted);
      found.push(matches[0]);
    }
    const unique = new Map(found.map((host) => [host.address.toLowerCase(), host]));
    return [...unique.values()];
  }

  function selectedHosts() {
    return state.devices.filter((device) => state.selected.has(device.address.toLowerCase()));
  }

  async function status() {
    const reply = await core("badble_status");
    state.devices = (reply.result && reply.result.devices) || [];
    for (const address of [...state.selected]) {
      if (!state.devices.some((d) => d.address.toLowerCase() === address.toLowerCase())) {
        state.selected.delete(address);
      }
    }
    saveSelected();
    print("Hosts:");
    if (!state.devices.length) print("No devices connected", "dim");
    for (const device of state.devices) {
      const name = device.name || device.address;
      const mark = state.selected.has(device.address.toLowerCase()) ? " *" : "";
      const live = device.connected ? " [connected]" : "";
      print(name + mark + live, device.connected ? "ok" : "");
    }
    if (state.selected.size) print("selected: " + [...state.selected].join(", "), "dim");
    renderHosts();
  }

  function renderHosts() {
    hostsBox.replaceChildren();
    if (!state.devices.length) {
      const empty = document.createElement("p");
      empty.className = "muted";
      empty.textContent = "No status yet. Run status after connecting USB.";
      hostsBox.appendChild(empty);
      return;
    }
    for (const device of state.devices) {
      const row = document.createElement("button");
      row.type = "button";
      row.className = "host-row" +
        (state.selected.has(device.address.toLowerCase()) ? " selected" : "") +
        (device.connected ? " connected" : "");
      const name = document.createElement("span");
      name.className = "host-name";
      name.textContent = device.name || device.address;
      const status = document.createElement("span");
      status.className = "host-state";
      status.textContent = device.connected ? "connected" : "paired";
      row.append(name, status);
      row.addEventListener("click", () => {
        const key = device.address.toLowerCase();
        if (state.selected.has(key)) state.selected.delete(key);
        else state.selected.add(key);
        saveSelected();
        renderHosts();
      });
      hostsBox.appendChild(row);
    }
  }

  async function submit(tool, args, progress) {
    const reply = await core("submit", { tool, args, request_id: "web-" + Date.now() });
    const id = reply.job.id;
    let last = "";
    for (let i = 0; i < 320; i++) {
      const jobReply = await core("get", { id });
      const job = jobReply.job;
      const message = job.progress && (job.progress.status || job.progress.profile);
      if (message && message !== last) {
        print(message, "dim");
        last = message;
        if (progress) progress(message);
      }
      if (!["queued", "running"].includes(job.state)) return job;
      await new Promise((resolve) => setTimeout(resolve, 250));
    }
    throw new Error("job timeout");
  }

  async function selectHosts(names) {
    if (!names.length) {
      await status();
      return;
    }
    const hosts = findHosts(names);
    state.selected = new Set(hosts.map((host) => host.address.toLowerCase()));
    saveSelected();
    renderHosts();
    await status();
  }

  async function connectHosts(names) {
    const hosts = names.length ? findHosts(names) : selectedHosts();
    if (!hosts.length) throw new Error("select a host first or use connect <host>");
    for (const host of hosts) {
      print("Connecting to " + (host.name || host.address) + "…", "dim");
      await submit("bluetooth.badble_connect", {
        address: host.address, name: "LambdaBLE", authorized: true,
      });
    }
    await status();
  }

  async function disconnectHosts() {
    print("Stopping BadBLE session…", "dim");
    await submit("bluetooth.badble_disconnect", {});
    await status();
  }

  function parsePayload(hosts, payload, interval) {
    if (!payload || !payload.trim()) throw new Error("payload is empty");
    if (interval < 5 || interval > 200) throw new Error("--keys-interval must be 5..200");
    return { hosts, payload, interval };
  }

  async function runPayload(hosts, payload, interval) {
    if (!Number.isInteger(interval) || interval < 5 || interval > 200) throw new Error("--keys-interval must be 5..200");
    const targets = hosts.length ? hosts : selectedHosts();
    if (!targets.length) throw new Error("select a host first or use --host <host>");
    if (!payload.trim()) throw new Error("payload is empty");
    for (const host of targets) {
      print("Running on " + (host.name || host.address) + "…", "dim");
      const job = await submit("bluetooth.badble", {
        address: host.address,
        payload,
        delay_ms: interval,
        name: "LambdaBLE",
        authorized: true,
      });
      print("Result: " + job.state + (job.error ? " " + job.error : ""), job.state === "completed" ? "ok" : "error");
    }
  }

  async function readRemoteFile(name) {
    const path = name.startsWith("/") ? name : DEFAULT_DIR + "/" + name;
    if (!path.startsWith(DEFAULT_DIR + "/")) throw new Error("use a file inside " + DEFAULT_DIR);
    return window.LexAdb.readFile(path);
  }

  async function listFiles() {
    try {
      const raw = await window.LexAdb.listFiles(DEFAULT_DIR);
      state.files = raw.split(/\r?\n/).map((line) => line.trim()).filter((name) => name.toLowerCase().endsWith(".txt"));
    } catch (_) {
      state.files = [];
    }
    return state.files;
  }

  function bytesToBase64(bytes) {
    let binary = "";
    const chunk = 0x8000;
    for (let i = 0; i < bytes.length; i += chunk) {
      binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
    }
    return btoa(binary);
  }

  async function writeRemoteFile(name, payload) {
    const clean = name.trim();
    if (!/^[A-Za-z0-9._-]+\.txt$/.test(clean)) throw new Error("use a simple .txt filename");
    const path = DEFAULT_DIR + "/" + clean;
    await window.LexAdb.writeFile(path, payload);
    return path;
  }

  async function openEditor(hosts) {
    state.editorHosts = hosts;
    editorText.value = localStorage.getItem("lambda-cli-buffer") || "STRING Welcome from LambdaOS";
    editorStatus.textContent = "The buffer stays in this browser until you save it.";
    if (typeof editor.showModal === "function") editor.showModal();
    else editor.setAttribute("open", "");
    setTimeout(() => editorText.focus(), 20);
  }

  function closeEditor() {
    localStorage.setItem("lambda-cli-buffer", editorText.value);
    if (typeof editor.close === "function") editor.close();
    else editor.removeAttribute("open");
    input.focus();
  }

  async function saveEditor() {
    const name = window.prompt("Save as (inside /sdcard/DuckyScript):", DEFAULT_SCRIPT);
    if (!name) return;
    try {
      const path = await writeRemoteFile(name, editorText.value);
      editorStatus.textContent = "Saved to " + path;
      print("Saved " + path, "ok");
    } catch (error) {
      editorStatus.textContent = "Error: " + error.message;
      fail(error.message);
    }
  }

  async function importEditor() {
    const name = window.prompt("Import from /sdcard/DuckyScript:", DEFAULT_SCRIPT);
    if (!name) return;
    try {
      const text = await readRemoteFile(name);
      editorText.value = text.replace(/\r/g, "").replace(/\n$/, "");
      editorStatus.textContent = "Imported " + name + " (new buffer, not linked)";
    } catch (error) {
      editorStatus.textContent = "Error: " + error.message;
      fail(error.message);
    }
  }

  function tokenize(line) {
    const tokens = [];
    let current = "";
    let quote = null;
    for (let i = 0; i < line.length; i++) {
      const ch = line[i];
      if (quote) {
        if (ch === quote) quote = null;
        else if (ch === "\\" && i + 1 < line.length && line[i + 1] === quote) current += line[++i];
        else current += ch;
      } else if (ch === "\"" || ch === "'") {
        quote = ch;
      } else if (/\s/.test(ch)) {
        if (current) { tokens.push(current); current = ""; }
      } else {
        current += ch;
      }
    }
    if (current) tokens.push(current);
    return tokens;
  }

  function help() {
    print("commands", "accent");
    print("  status                         paired and connected hosts");
    print("  select <host> [host...]        choose one or more hosts");
    print("  connect <host>                 connect from the S10");
    print("  disconnect                     stop the Core BadBLE session");
    print("  bluetooth.badble --host s23u --payload \"STRING hola\\nENTER\"");
    print("  bluetooth.badble --host s23u --payload LambduckyScript.txt");
    print("  bluetooth.badble --payload     open the payload editor");
    print("  editor                         open the payload editor");
    print("  clear · help · exit", "dim");
    print("  ↑/↓ history · Tab completes commands and hosts", "dim");
  }

  async function runCommand(line) {
    saveHistory(line);
    print("lambda-cli> " + line, "command");
    const args = tokenize(line);
    if (!args.length) return;
    if (args[0] === "clear") { output.replaceChildren(); printBanner(); return; }
    if (args[0] === "help" || args[0] === "?") { help(); return; }
    if (args[0] === "exit" || args[0] === "quit") { print("The web console stays open; use Disconnect to close USB.", "dim"); return; }
    if (args[0] === "editor") { await openEditor(args.slice(1)); return; }
    if (args[0] === "badble") args[0] = "bluetooth.badble";
    if (args[0] === "bluetooth.badble") args.shift();
    else if (!COMMANDS.includes(args[0])) throw new Error("unknown command: " + args[0]);

    if (args[0] === "status") { await status(); return; }
    if (args[0] === "select") { await selectHosts(args.slice(1)); return; }
    if (args[0] === "connect") { await connectHosts(args.slice(1)); return; }
    if (args[0] === "disconnect") { await disconnectHosts(); return; }

    let hosts = [];
    let payload = null;
    let interval = 5;
    for (let i = 0; i < args.length; i++) {
      if (args[i] === "--host") {
        if (!args[i + 1]) throw new Error("--host needs a value");
        hosts.push(args[++i]);
      } else if (args[i] === "--payload") {
        if (!args[i + 1] || args[i + 1].startsWith("--")) {
          await openEditor(hosts);
          return;
        }
        payload = args[++i];
      } else if (args[i] === "--keys-interval" || args[i] === "--interval") {
        interval = Number(args[++i]);
      } else {
        throw new Error("unknown option: " + args[i]);
      }
    }
    if (payload === null) { await openEditor(hosts); return; }
    let text = payload.replace(/\\n/g, "\n");
    if (!text.includes("\n") && (text.startsWith("/") || text.toLowerCase().endsWith(".txt"))) {
      text = await readRemoteFile(text);
    }
    const targets = hosts.length ? findHosts(hosts) : selectedHosts();
    await runPayload(targets, text, interval);
  }

  async function submitLine(line) {
    if (!line.trim()) return;
    input.value = "";
    try {
      await runCommand(line);
    } catch (error) {
      fail(error && error.message ? error.message : String(error));
    }
    input.focus();
  }

  prompt.addEventListener("submit", (event) => {
    event.preventDefault();
    submitLine(input.value);
  });

  input.addEventListener("keydown", (event) => {
    if (event.key === "ArrowUp") {
      event.preventDefault();
      state.historyIndex = Math.max(0, state.historyIndex - 1);
      input.value = state.history[state.historyIndex] || "";
    } else if (event.key === "ArrowDown") {
      event.preventDefault();
      state.historyIndex = Math.min(state.history.length, state.historyIndex + 1);
      input.value = state.history[state.historyIndex] || "";
    } else if (event.key === "Tab") {
      event.preventDefault();
      const before = input.value;
      const words = before.split(/\s+/);
      const current = words[words.length - 1] || "";
      let options = COMMANDS;
      if (words.length > 1 && ["--host", "select", "connect"].includes(words[words.length - 2])) {
        options = state.devices.flatMap((d) => [d.name, d.address].filter(Boolean));
      } else if (words.length > 1 && words[words.length - 2] === "--payload") {
        options = state.files.length ? state.files : [DEFAULT_SCRIPT];
      }
      const matches = [...new Set(options)].filter((value) => value && value.startsWith(current));
      if (matches.length === 1) {
        words[words.length - 1] = matches[0];
        input.value = words.join(" ");
      } else if (matches.length > 1) {
        print(matches.join("  "), "dim");
      }
    }
  });

  usbButton.addEventListener("click", connectUsb);
  usbDisconnect.addEventListener("click", disconnectUsb);
  $("quickStatus").addEventListener("click", () => submitLine("status"));
  document.querySelectorAll("[data-command]").forEach((button) => {
    button.addEventListener("click", () => {
      input.value = button.dataset.command;
      input.focus();
    });
  });
  editor.addEventListener("close", () => localStorage.setItem("lambda-cli-buffer", editorText.value));
  $("editorRun").addEventListener("click", async () => {
    const text = editorText.value;
    localStorage.setItem("lambda-cli-buffer", text);
    closeEditor();
    try {
      const targets = state.editorHosts.length ? findHosts(state.editorHosts) : selectedHosts();
      await runPayload(targets, text, 5);
    } catch (error) { fail(error.message); }
  });
  $("editorSave").addEventListener("click", saveEditor);
  $("editorImport").addEventListener("click", importEditor);
  editorText.addEventListener("keydown", (event) => {
    if (event.key === "Enter" && (event.ctrlKey || event.metaKey)) {
      event.preventDefault();
      $("editorRun").click();
    }
  });

  // Prime the file list only after connecting; failures are non-fatal.
  usbButton.addEventListener("click", () => { listFiles().catch(() => {}); });

  state.historyIndex = state.history.length;
  updateUsb();
  printBanner();
  if (!supported()) {
    $("supportNote").hidden = false;
    print("WebUSB is not available in this browser. Use Chrome or Edge over HTTPS.", "error");
  } else if (!window.isSecureContext) {
    $("supportNote").hidden = false;
    print("WebUSB requires a secure context (HTTPS or localhost).", "error");
  }
})();
