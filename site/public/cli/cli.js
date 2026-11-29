(() => {
  "use strict";

  const $ = (id) => document.getElementById(id);
  const output = $("output");
  const input = $("command");
  const prompt = $("prompt");
  const usbButton = $("usbConnect");
  const usbDisconnect = $("usbDisconnect");
  const usbState = $("usbState");
  const terminalAuth = $("terminalAuth");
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
    "status", "tools", "catalog", "run", "call", "hosts", "select", "connect",
    "disconnect", "editor", "clear", "help", "exit", "--host", "--payload",
    "--keys-interval", "--json",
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
      showWebCliApproval: (request, client, origin) => {
        if (!/^[A-Za-z0-9-]{1,80}$/.test(request)) throw new Error("invalid approval request");
        return rawAdb.shell("am start -n org.lambdaproject.lambda/.WebCliAuthActivity"
          + " --es request " + shellQuote(request)
          + " --es client " + shellQuote(client)
          + " --es origin " + shellQuote(origin));
      },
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
    authorized: false,
    approvalId: null,
    webToken: null,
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
    usbState.textContent = connected ? (state.authorized ? "USB authorized" : "Waiting for S10 approval") : "USB not connected";
    usbDisconnect.hidden = !connected;
    usbButton.disabled = connected;
    terminalAuth.textContent = connected ? (state.authorized ? "S10 authorized" : "approve on S10") : "USB not connected";
    input.disabled = false;
    $("terminalDevice").textContent = connected ? (window.LexAdb.deviceName() || "device") : "no device";
    if (!connected) state.devices = [];
  }

  async function requestWebCli() {
    const request = await core("web_cli_request", {
      client: "Lambda CLI Web", origin: location.origin,
    }, true);
    state.approvalId = request.request_id;
    try {
      await window.LexAdb.showWebCliApproval(request.request_id, "Lambda CLI Web", location.origin);
      print("Approval screen opened on the S10. Tap Permitir or Denegar.", "dim");
    } catch (_) {
      print("Could not open the full-screen prompt; use the S10 notification instead.", "dim");
    }
    for (let i = 0; i < 240; i++) {
      const reply = await core("web_cli_status", { request_id: state.approvalId }, true);
      if (reply.state === "allowed") {
        state.webToken = reply.token || null;
        if (!state.webToken) throw new Error("S10 approved without a web token; update Lambda Core.");
        return;
      }
      if (reply.state === "denied") throw new Error("Access denied on the S10.");
      if (reply.state === "expired") throw new Error("The approval request expired on the S10.");
      await new Promise((resolve) => setTimeout(resolve, 500));
    }
    throw new Error("Timed out waiting for S10 approval.");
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
      state.authorized = false;
      updateUsb();
      print("USB connected. Requesting access approval on the S10…", "dim");
      await requestWebCli();
      state.authorized = true;
      updateUsb();
      print("Approved on the S10. Reading Lambda Core…", "dim");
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
    state.authorized = false;
    state.approvalId = null;
    state.webToken = null;
    updateUsb();
    print("USB disconnected.", "dim");
  }

  async function core(method, args = {}, exempt = false) {
    if (!state.device) throw new Error("Connect USB first.");
    if (!state.authorized && !exempt) throw new Error("Approve this browser on the S10 first.");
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
    const reply = await core("status");
    print("Lambda Core " + (reply.version || "?") + " · " + ((reply.tools || []).length) + " tools", "accent");
    print("pid " + (reply.pid ?? "?") + " · active jobs " + (reply.active ?? "?"));
    print("privilege: " + (reply.privilege || "allowlisted Core operations"), "dim");
  }

  async function refreshHosts(show = false) {
    const reply = await core("badble_status");
    state.devices = (reply.result && reply.result.devices) || [];
    for (const address of [...state.selected]) {
      if (!state.devices.some((d) => d.address.toLowerCase() === address.toLowerCase())) state.selected.delete(address);
    }
    saveSelected();
    if (show) {
      print("HID hosts:");
      if (!state.devices.length) print("No devices connected", "dim");
      for (const device of state.devices) {
        print((device.name || device.address) +
          (state.selected.has(device.address.toLowerCase()) ? " *" : "") +
          (device.connected ? " [connected]" : ""), device.connected ? "ok" : "");
      }
    }
    return state.devices;
  }

  async function tools() {
    const reply = await core("catalog");
    state.toolNames = (reply.tools || []).map((entry) => entry.name);
    for (const entry of reply.tools || []) {
      print(entry.name + "  —  " + (entry.effect || "Core operation"));
    }
  }

  async function submit(tool, args = {}, progress = null) {
    if (!state.webToken || !state.approvalId) throw new Error("Approve this browser on the S10 first.");
    const reply = await core("web_submit", {
      approval_id: state.approvalId,
      request_id: "web-" + Date.now() + "-" + Math.random().toString(36).slice(2, 8),
      token: state.webToken,
      tool,
      args,
    });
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
    await refreshHosts();
    if (!names.length) {
      await refreshHosts(true);
      return;
    }
    const hosts = findHosts(names);
    state.selected = new Set(hosts.map((host) => host.address.toLowerCase()));
    saveSelected();
    await refreshHosts(true);
  }

  async function connectHosts(names) {
    await refreshHosts();
    const hosts = names.length ? findHosts(names) : selectedHosts();
    if (!hosts.length) throw new Error("select a host first or use connect <host>");
    for (const host of hosts) {
      print("Connecting to " + (host.name || host.address) + "…", "dim");
      await submit("bluetooth.badble_connect", {
        address: host.address, name: "LambdaBLE", authorized: true,
      });
    }
    await refreshHosts(true);
  }

  async function disconnectHosts() {
    print("Stopping BadBLE session…", "dim");
    await submit("bluetooth.badble_disconnect", {});
    await refreshHosts(true);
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
    print("Lambda CLI · Core terminal", "accent");
    print("  status                         Core version, tools and active jobs");
    print("  tools                          list every allowlisted Core tool");
    print("  run <tool> [--key value]       submit any Core tool");
    print("  run wifi.scan                  examples: wifi.scan, system.capabilities");
    print("  run bluetooth.scan_all --seconds 12");
    print("  run <tool> --json '{\"authorized\":true,\"address\":\"AA:BB:...\"}'");
    print("  hosts                          BadBLE paired/connected hosts");
    print("  select <host> · connect <host> · disconnect");
    print("  editor                         DuckyScript payload buffer");
    print("  clear · help · exit", "dim");
    print("  ↑/↓ history · Tab completes commands, tools and hosts", "dim");
  }

  function scalar(value) {
    if (value === "true") return true;
    if (value === "false") return false;
    if (value === "null") return null;
    if (/^-?\d+(?:\.\d+)?$/.test(value)) return Number(value);
    if (value.startsWith("{") || value.startsWith("[")) {
      try { return JSON.parse(value); } catch (_) { throw new Error("invalid JSON value: " + value); }
    }
    return value;
  }

  function toolArgs(values) {
    const args = {};
    for (let i = 0; i < values.length; i++) {
      const token = values[i];
      if (!token.startsWith("--")) throw new Error("expected --key, got " + token);
      if (token === "--json") {
        if (!values[++i]) throw new Error("--json needs an object");
        const extra = JSON.parse(values[i]);
        if (!extra || Array.isArray(extra) || typeof extra !== "object") throw new Error("--json must be an object");
        Object.assign(args, extra);
      } else {
        if (i + 1 >= values.length || values[i + 1].startsWith("--")) throw new Error(token + " needs a value");
        args[token.slice(2)] = scalar(values[++i]);
      }
    }
    return args;
  }

  async function runTool(tool, values) {
    if (!tool) throw new Error("run needs a Core tool name");
    const args = toolArgs(values);
    const job = await submit(tool, args);
    print("Result: " + job.state + (job.error ? " · " + job.error : ""), job.state === "completed" ? "ok" : "error");
    if (job.result) {
      const text = JSON.stringify(job.result, null, 2);
      print(text.length > 12000 ? text.slice(0, 12000) + "\n…" : text, "dim");
    }
  }

  async function runCommand(line) {
    saveHistory(line);
    print("lambda-cli> " + line, "command");
    const args = tokenize(line);
    if (!args.length) return;
    if (args[0] === "clear") { output.replaceChildren(); printBanner(); return; }
    if (args[0] === "help" || args[0] === "?") { help(); return; }
    if (args[0] === "exit" || args[0] === "quit") { print("The web console stays open; use Disconnect USB to close the transport.", "dim"); return; }
    if (args[0] === "editor") { await openEditor(args.slice(1)); return; }
    if (args[0] === "status") { await status(); return; }
    if (args[0] === "tools" || args[0] === "catalog") { await tools(); return; }
    if (args[0] === "run" || args[0] === "call") { await runTool(args[1], args.slice(2)); return; }
    if (args[0] === "hosts") { await refreshHosts(true); return; }
    if (args[0] === "select") { await selectHosts(args.slice(1)); return; }
    if (args[0] === "connect") { await connectHosts(args.slice(1)); return; }
    if (args[0] === "disconnect") { await disconnectHosts(); return; }
    // Direct tool invocation is convenient for catalog names like system.capabilities.
    if (args[0].includes(".") && args[0] !== "bluetooth.badble") { await runTool(args[0], args.slice(1)); return; }
    if (args[0] === "badble") args[0] = "bluetooth.badble";
    if (args[0] !== "bluetooth.badble") throw new Error("unknown command: " + args[0]);
    args.shift();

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
    await refreshHosts();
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
