"use strict";

/* Loka AI web preview. All understanding happens server-side in the app's Kotlin engine;
   this file only renders the phone UI and relays text/voice. */

const $ = (id) => document.getElementById(id);
const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC";

const state = {
  language: storageGet("loka.language") || "ENGLISH",
  languages: [],
  copy: null,
  replies: null,
  status: null,
  mode: "actions",
  clarifyFrom: null,
  pendingDelete: null,
  lastReply: "",
  busy: false,
  chat: [],
  notifiedReminders: new Set(),
};

/* ---------- helpers ---------- */

function storageGet(key) {
  try { return localStorage.getItem(key); } catch { return null; }
}
function storageSet(key, value) {
  try { localStorage.setItem(key, value); } catch { /* storage unavailable: keep in memory only */ }
}

function el(tag, props = {}, children = []) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (value === undefined || value === null || value === false) continue;
    if (key === "text") node.textContent = value;
    else if (key === "className") node.className = value;
    else if (key.startsWith("on")) node.addEventListener(key.slice(2), value);
    else node.setAttribute(key, value === true ? "" : value);
  }
  for (const child of [].concat(children)) if (child) node.append(child);
  return node;
}

function icon(path) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("aria-hidden", "true");
  const p = document.createElementNS("http://www.w3.org/2000/svg", "path");
  p.setAttribute("d", path);
  svg.append(p);
  return svg;
}
const TRASH = "M4 7h16M10 11v6m4-6v6M6 7l1 13h10l1-13M9 7V4h6v3";

async function api(path, options = {}) {
  const res = await fetch(path, {
    headers: options.body ? { "Content-Type": "application/json" } : {},
    ...options,
    body: options.body ? JSON.stringify(options.body) : undefined,
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok && !data.reply) throw new Error(data.error || `Request failed (${res.status})`);
  return data;
}

function langInfo() {
  return state.languages.find((l) => l.id === state.language) || { id: "ENGLISH", name: "English", code: "en-IN" };
}

function speechCode() {
  const code = langInfo().code;
  return code === "od-IN" ? "or-IN" : code; // browsers use the ISO "or" tag for Odia
}

function formatWhen(millis) {
  return new Date(millis).toLocaleString(undefined, { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });
}

let toastTimer;
function toast(message) {
  const t = $("toast");
  t.textContent = message;
  t.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.hidden = true; }, 4200);
}

/* ---------- copy & language ---------- */

async function loadCopy() {
  const data = await api(`/api/copy?language=${encodeURIComponent(state.language)}`);
  state.copy = data.ui;
  state.replies = data.replies;
  applyCopy();
}

function applyCopy() {
  const c = state.copy;
  if (!c) return;
  document.documentElement.lang = langInfo().code.split("-")[0];
  $("greetingText").textContent = c.greeting;
  $("languageName").textContent = langInfo().name;
  $("tabActions").textContent = c.actionsTab;
  $("tabChat").textContent = c.chatTab;
  $("notesTitle").textContent = c.savedNotes;
  $("memoryLabel").textContent = c.memoryOn;
  $("clearChatBtn").textContent = c.clear;
  $("languageTitle").textContent = c.languageDialogTitle;
  $("languageClose").textContent = c.close;
  $("playBtn").textContent = c.play;
  $("copyBtn").textContent = c.copy;
  $("composerInput").placeholder = state.mode === "chat" ? c.chatHint : "Type a command…";
  if (!state.lastReply) $("responseText").textContent = c.initialPrompt;
  setMic(state.busy ? "working" : "ready");
  renderLanguages();
}

function renderLanguages() {
  const list = $("languageList");
  list.replaceChildren(
    ...state.languages.map((lang) =>
      el("button", {
        type: "button",
        "aria-pressed": String(lang.id === state.language),
        onclick: () => chooseLanguage(lang.id),
      }, [el("span", { text: lang.name }), el("small", { text: lang.code })])
    )
  );
}

async function chooseLanguage(id) {
  state.language = id;
  storageSet("loka.language", id);
  closeSheet("languageSheet");
  await loadCopy();
}

/* ---------- status ---------- */

async function loadStatus() {
  const s = await api("/api/status");
  state.status = s;
  state.languages = s.languages;
  const key = $("keyStatus");
  key.replaceChildren(
    el("span", { className: `dot ${s.apiKeyConfigured ? "ok" : "warn"}` }),
    document.createTextNode(
      s.apiKeyConfigured
        ? "Sarvam API key configured: online NLU, Chat and news translation are on."
        : `${s.apiKeyMessage} Without it, Chat and news translation are off; everything else works.`
    )
  );
  $("engineBadge").textContent = s.apiKeyConfigured ? "Sarvam + on-device" : "On-device";
  $("engineBadge").classList.toggle("online", s.apiKeyConfigured);
  $("chatKeyNote").textContent = s.apiKeyConfigured ? "Chat uses Sarvam AI." : "Chat needs a Sarvam API key.";
  if (s.apk.available) {
    $("apkSize").textContent = `· ${(s.apk.sizeBytes / 1048576).toFixed(1)} MB`;
  } else {
    $("apkLink").classList.add("disabled");
    $("apkLink").setAttribute("aria-disabled", "true");
    $("apkSize").textContent = "· not bundled";
  }
}

/* ---------- mic state ---------- */

function setMic(mode) {
  const c = state.copy || {};
  const mic = $("micBtn");
  mic.classList.toggle("listening", mode === "listening");
  mic.classList.toggle("working", mode === "working");
  const label = { ready: c.tapToSpeak, listening: c.listeningTapToFinish, working: c.processingAction }[mode];
  $("micLabel").textContent = label || "";
  mic.setAttribute("aria-label", mode === "listening" ? (c.stop || "Stop") : (c.tapToSpeak || "Tap to speak"));
}

/* ---------- actions mode ---------- */

async function runCommand(text, fromVoice = false) {
  text = text.trim();
  if (!text || state.busy) return;
  if (state.mode === "chat") return runChat(text, fromVoice);
  state.busy = true;
  setMic("working");
  $("transcript").hidden = false;
  $("transcript").textContent = `“${text}”`;
  $("intentSummary").hidden = true;
  $("responseText").textContent = state.copy ? state.copy.working : "…";
  try {
    const result = await api("/api/command", {
      method: "POST",
      body: {
        text,
        language: state.language,
        timeZone,
        clarifyFrom: state.clarifyFrom,
        pendingDelete: state.pendingDelete,
      },
    });
    renderResult(result);
    if (fromVoice) speak(result.reply);
  } catch (err) {
    $("responseText").textContent = err.message;
  } finally {
    state.busy = false;
    setMic("ready");
  }
}

function renderResult(r) {
  state.clarifyFrom = r.clarifyFrom || null;
  state.pendingDelete = r.pendingDelete || null;
  state.lastReply = r.reply || "";

  $("intentSummary").hidden = !r.summary;
  $("intentSummary").textContent = r.summary || "";
  $("responseText").textContent = r.reply || "";
  $("responseTools").hidden = !r.reply;
  $("confirmRow").hidden = !state.pendingDelete;

  const safety = $("safetyBlock");
  safety.hidden = !(r.safety && r.safety.mapsUrl);
  safety.replaceChildren();
  if (r.safety && r.safety.mapsUrl) {
    safety.append(el("a", { href: r.safety.mapsUrl, target: "_blank", rel: "noopener noreferrer", text: r.safety.mapsLabel }));
  }

  const cards = (r.actions || []).map(renderAction).filter(Boolean);
  $("actionCards").replaceChildren(...cards);
  renderNews(r.news);

  const kinds = new Set((r.actions || []).map((a) => a.kind));
  if (kinds.has("note") || kinds.has("reminder") || kinds.has("delete")) refreshLists();
  if (kinds.has("snake")) openSnake();
  $("engineBadge").textContent = r.engine === "sarvam" ? "Sarvam NLU" : "On-device";
  $("engineBadge").classList.toggle("online", r.engine === "sarvam");
}

const STATUS_TEXT = { done: "Done", device: "On phone", link: "Open", confirm: "Confirm", failed: "Unavailable" };

function renderAction(a) {
  if (a.kind === "snake" || a.kind === "news") return null;
  let detail = a.detail;
  if (a.kind === "reminder" && a.reminder) detail = `${a.reminder.title} · ${formatWhen(a.reminder.triggerAtMillis)}`;
  if (a.kind === "note" && a.note) detail = a.note.content;
  if (a.kind === "delete" && a.status === "confirm") detail = `${a.matches} matching item${a.matches === 1 ? "" : "s"}`;
  return el("div", { className: "action" }, [
    el("div", { className: "action-top" }, [
      el("span", { className: "action-label", text: a.label }),
      el("span", { className: `badge ${a.status}`, text: STATUS_TEXT[a.status] || a.status }),
    ]),
    detail ? el("p", { text: detail }) : null,
    a.url ? el("a", { href: a.url, target: "_blank", rel: "noopener noreferrer", text: "Open in browser ›" }) : null,
  ]);
}

function renderNews(news) {
  const block = $("newsBlock");
  block.replaceChildren();
  block.hidden = !news;
  if (!news) return;
  const items = news.items || [];
  if (state.copy && items.length) {
    block.append(el("p", { className: "news-note", text: `${state.copy.latestStories} · ${state.copy.tapStoryToOpenSource}` }));
  }
  if (news.note) block.append(el("p", { className: "news-note", text: news.note }));
  for (const item of items) {
    const body = el("div", {}, [
      el("h4", { text: item.title }),
      el("p", { text: [item.source, item.summary && item.summary !== item.title ? item.summary.slice(0, 140) : ""].filter(Boolean).join(" · ") }),
    ]);
    const img = item.imageUrl ? el("img", { src: item.imageUrl, alt: "", loading: "lazy", referrerpolicy: "no-referrer" }) : null;
    const children = [body, img];
    block.append(item.articleUrl
      ? el("a", { className: "story", href: item.articleUrl, target: "_blank", rel: "noopener noreferrer" }, children)
      : el("div", { className: "story" }, children));
  }
}

/* ---------- chat mode ---------- */

function renderChat() {
  const log = $("chatLog");
  log.replaceChildren(...state.chat.map((m) => el("li", { className: `bubble ${m.role}`, text: m.text })));
  log.lastElementChild?.scrollIntoView({ block: "end" });
}

async function runChat(text, fromVoice) {
  state.chat.push({ role: "user", text });
  renderChat();
  state.busy = true;
  setMic("working");
  try {
    const history = state.chat.filter((m) => m.role !== "notice").slice(0, -1);
    const r = await api("/api/chat", { method: "POST", body: { message: text, history, language: state.language, timeZone } });
    state.chat.push({ role: r.apiKeyMissing ? "notice" : "assistant", text: r.reply });
    if (r.safety && r.safety.mapsUrl) state.chat.push({ role: "notice", text: `${r.safety.mapsLabel}: ${r.safety.mapsUrl}` });
    if (fromVoice && !r.apiKeyMissing) speak(r.reply);
  } catch (err) {
    state.chat.push({ role: "notice", text: err.message });
  } finally {
    state.busy = false;
    setMic("ready");
    renderChat();
  }
}

function setMode(mode) {
  state.mode = mode;
  $("tabActions").setAttribute("aria-selected", String(mode === "actions"));
  $("tabChat").setAttribute("aria-selected", String(mode === "chat"));
  $("actionsView").hidden = mode !== "actions";
  $("chatView").hidden = mode !== "chat";
  applyCopy();
  if (mode === "chat") renderChat();
}

/* ---------- notes & reminders ---------- */

async function refreshLists() {
  const [{ notes }, { reminders }] = await Promise.all([api("/api/notes"), api("/api/reminders")]);
  const c = state.copy || {};
  const now = Date.now();
  $("notesList").replaceChildren(
    ...(notes.length
      ? notes.map((n) => listItem(n.content, formatWhen(n.createdAt), () => removeItem(`/api/notes/${n.id}`)))
      : [el("li", { className: "empty", text: c.noNotesSaved || "No notes saved yet." })])
  );
  $("remindersList").replaceChildren(
    ...(reminders.length
      ? reminders.map((r) => listItem(r.title, formatWhen(r.triggerAtMillis), () => removeItem(`/api/reminders/${r.id}`), r.triggerAtMillis <= now))
      : [el("li", { className: "empty", text: "No reminders yet." })])
  );
  state.reminders = reminders;
}

function listItem(title, when, onDelete, due = false) {
  return el("li", { className: due ? "due" : "" }, [
    el("div", {}, [el("span", { text: title }), el("span", { className: "when", text: when })]),
    el("button", { type: "button", className: "icon-btn", "aria-label": `Delete ${title}`, onclick: onDelete }, [icon(TRASH)]),
  ]);
}

async function removeItem(path) {
  await api(path, { method: "DELETE" }).catch(() => {});
  refreshLists();
}

function checkDueReminders() {
  const now = Date.now();
  for (const r of state.reminders || []) {
    if (r.triggerAtMillis <= now && now - r.triggerAtMillis < 10 * 60 * 1000 && !state.notifiedReminders.has(r.id)) {
      state.notifiedReminders.add(r.id);
      toast(`⏰ ${r.title}`);
      refreshLists();
    }
  }
}

/* ---------- voice ---------- */

/* Like the phone: with a Sarvam key, voice goes to Sarvam speech-to-text; without one, the
   browser's own recognizer is the fallback, and if that can't run we say the key is not set. */
const Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
let recognizer = null;
let recording = null;

function keyMissingMessage() {
  return (state.replies && state.replies.apiKeyMissing) || state.status?.apiKeyMessage
    || "API key not configured. Please add your key to enable this feature.";
}

function showVoiceKeyMissing() {
  const message = keyMissingMessage();
  $("responseText").textContent = message;
  $("transcript").hidden = true;
  toast(message);
  $("composerInput").focus();
}

function toggleListening() {
  if (state.busy) return;
  if (recording) { recording.stop(); return; }
  if (recognizer) { recognizer.stop(); return; }
  window.speechSynthesis?.cancel();
  if (state.status?.apiKeyConfigured) { startSarvamRecording(); return; }
  if (!Recognition) { showVoiceKeyMissing(); return; }
  startBrowserRecognition();
}

async function startSarvamRecording() {
  let stream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  } catch {
    toast("Microphone permission was denied. You can type instead.");
    return;
  }
  const AudioCtx = window.AudioContext || window.webkitAudioContext;
  const ctx = new AudioCtx();
  const source = ctx.createMediaStreamSource(stream);
  const processor = ctx.createScriptProcessor(4096, 1, 1);
  const chunks = [];
  processor.onaudioprocess = (e) => chunks.push(new Float32Array(e.inputBuffer.getChannelData(0)));
  source.connect(processor);
  processor.connect(ctx.destination);
  const autoStop = setTimeout(() => recording?.stop(), 30000);

  recording = {
    stop: async () => {
      clearTimeout(autoStop);
      recording = null;
      processor.disconnect();
      source.disconnect();
      stream.getTracks().forEach((t) => t.stop());
      const wav = encodeWav(chunks, ctx.sampleRate, 16000);
      ctx.close();
      await transcribeWithSarvam(wav);
    },
  };
  setMic("listening");
}

async function transcribeWithSarvam(wav) {
  state.busy = true;
  setMic("working");
  let data = {};
  try {
    const res = await fetch(`/api/transcribe?language=${encodeURIComponent(state.language)}`, {
      method: "POST",
      headers: { "Content-Type": "audio/wav" },
      body: wav,
    });
    data = await res.json().catch(() => ({}));
  } catch {
    data = { error: "I couldn't transcribe that. Please try again or type your command." };
  }
  state.busy = false;
  setMic("ready");
  if (data.apiKeyMissing) showVoiceKeyMissing();
  else if (data.transcript) await runCommand(data.transcript, true);
  else toast(data.error || "I couldn't hear anything. Please try again.");
}

/** Downsamples Float32 mic audio to 16 kHz mono and wraps it as 16-bit PCM WAV for Sarvam Saaras. */
function encodeWav(chunks, inputRate, outputRate) {
  const length = chunks.reduce((n, c) => n + c.length, 0);
  const input = new Float32Array(length);
  let offset = 0;
  for (const c of chunks) { input.set(c, offset); offset += c.length; }
  const ratio = inputRate / outputRate;
  const samples = Math.floor(input.length / ratio);
  const buffer = new ArrayBuffer(44 + samples * 2);
  const view = new DataView(buffer);
  const writeStr = (pos, s) => { for (let i = 0; i < s.length; i++) view.setUint8(pos + i, s.charCodeAt(i)); };
  writeStr(0, "RIFF"); view.setUint32(4, 36 + samples * 2, true); writeStr(8, "WAVE");
  writeStr(12, "fmt "); view.setUint32(16, 16, true); view.setUint16(20, 1, true); view.setUint16(22, 1, true);
  view.setUint32(24, outputRate, true); view.setUint32(28, outputRate * 2, true);
  view.setUint16(32, 2, true); view.setUint16(34, 16, true);
  writeStr(36, "data"); view.setUint32(40, samples * 2, true);
  for (let i = 0; i < samples; i++) {
    // Average the source samples that fall into this output sample (simple low-pass + decimate).
    const start = Math.floor(i * ratio);
    const end = Math.min(input.length, Math.floor((i + 1) * ratio));
    let sum = 0;
    for (let j = start; j < end; j++) sum += input[j];
    const s = Math.max(-1, Math.min(1, sum / Math.max(1, end - start)));
    view.setInt16(44 + i * 2, s < 0 ? s * 0x8000 : s * 0x7fff, true);
  }
  return new Blob([buffer], { type: "audio/wav" });
}

function startBrowserRecognition() {
  recognizer = new Recognition();
  recognizer.lang = speechCode();
  recognizer.interimResults = true;
  recognizer.maxAlternatives = 1;
  let finalText = "";
  recognizer.onresult = (event) => {
    let interim = "";
    for (let i = event.resultIndex; i < event.results.length; i++) {
      const piece = event.results[i][0].transcript;
      if (event.results[i].isFinal) finalText += piece; else interim += piece;
    }
    $("transcript").hidden = false;
    $("transcript").textContent = `“${(finalText + interim).trim()}”`;
  };
  recognizer.onerror = (event) => {
    if (event.error === "not-allowed") toast("Microphone permission was denied. You can type instead.");
    else if (event.error === "audio-capture") toast("No microphone was found. You can type instead.");
    else if (event.error !== "no-speech" && event.error !== "aborted") {
      // The browser's speech service is unavailable ("network", "service-not-allowed", …):
      // the reliable voice path is Sarvam, which needs a key.
      showVoiceKeyMissing();
    }
  };
  recognizer.onend = () => {
    recognizer = null;
    setMic("ready");
    if (finalText.trim()) runCommand(finalText, true);
  };
  recognizer.start();
  setMic("listening");
}

function speak(text) {
  if (!text || !window.speechSynthesis) return;
  window.speechSynthesis.cancel();
  const utterance = new SpeechSynthesisUtterance(text);
  utterance.lang = speechCode();
  const voice = speechSynthesis.getVoices().find((v) => v.lang.replace("_", "-").toLowerCase().startsWith(utterance.lang.slice(0, 2).toLowerCase()));
  if (voice) utterance.voice = voice;
  speechSynthesis.speak(utterance);
}

/* ---------- sheets ---------- */

let lastFocus = null;
function openSheet(id) {
  lastFocus = document.activeElement;
  $(id).hidden = false;
  $(id).querySelector("button")?.focus();
}
function closeSheet(id) {
  $(id).hidden = true;
  if (id === "snakeSheet") snake.stop();
  lastFocus?.focus?.();
}

/* ---------- snake ---------- */

const snake = (() => {
  const GRID = 15;
  let body, dir, nextDir, food, score, timer;
  const best = () => Number(storageGet("loka.snakeBest") || 0);
  const canvas = $("snakeCanvas");
  const ctx = canvas.getContext("2d");
  const cell = canvas.width / GRID;

  function placeFood() {
    do {
      food = { x: Math.floor(Math.random() * GRID), y: Math.floor(Math.random() * GRID) };
    } while (body.some((p) => p.x === food.x && p.y === food.y));
  }

  function reset() {
    body = [{ x: 7, y: 7 }, { x: 6, y: 7 }, { x: 5, y: 7 }];
    dir = nextDir = { x: 1, y: 0 };
    score = 0;
    placeFood();
    $("snakeScore").textContent = "0";
    $("snakeBest").textContent = String(best());
  }

  function step() {
    dir = nextDir;
    const head = { x: (body[0].x + dir.x + GRID) % GRID, y: (body[0].y + dir.y + GRID) % GRID };
    if (body.some((p) => p.x === head.x && p.y === head.y)) {
      if (score > best()) storageSet("loka.snakeBest", String(score));
      toast(`Game over · ${score}`);
      reset();
      return draw();
    }
    body.unshift(head);
    if (head.x === food.x && head.y === food.y) {
      score += 1;
      $("snakeScore").textContent = String(score);
      placeFood();
    } else {
      body.pop();
    }
    draw();
  }

  function draw() {
    ctx.fillStyle = "#0B0E21";
    ctx.fillRect(0, 0, canvas.width, canvas.height);
    ctx.fillStyle = "#58C7F7";
    ctx.beginPath();
    ctx.arc(food.x * cell + cell / 2, food.y * cell + cell / 2, cell / 2.6, 0, Math.PI * 2);
    ctx.fill();
    body.forEach((p, i) => {
      ctx.fillStyle = i === 0 ? "#A995FF" : "#856BFA";
      ctx.fillRect(p.x * cell + 1, p.y * cell + 1, cell - 2, cell - 2);
    });
  }

  function turn(name) {
    const d = { up: { x: 0, y: -1 }, down: { x: 0, y: 1 }, left: { x: -1, y: 0 }, right: { x: 1, y: 0 } }[name];
    if (d && !(d.x === -dir.x && d.y === -dir.y)) nextDir = d;
  }

  let touchStart = null;
  canvas.addEventListener("pointerdown", (e) => { touchStart = { x: e.clientX, y: e.clientY }; });
  canvas.addEventListener("pointerup", (e) => {
    if (!touchStart) return;
    const dx = e.clientX - touchStart.x;
    const dy = e.clientY - touchStart.y;
    if (Math.max(Math.abs(dx), Math.abs(dy)) > 20) turn(Math.abs(dx) > Math.abs(dy) ? (dx > 0 ? "right" : "left") : (dy > 0 ? "down" : "up"));
    touchStart = null;
  });

  return {
    start() { reset(); draw(); clearInterval(timer); timer = setInterval(step, 160); },
    stop() { clearInterval(timer); },
    turn,
  };
})();

function openSnake() {
  openSheet("snakeSheet");
  snake.start();
}

/* ---------- wiring ---------- */

function wire() {
  $("micBtn").addEventListener("click", toggleListening);
  $("composer").addEventListener("submit", (e) => {
    e.preventDefault();
    const input = $("composerInput");
    const text = input.value;
    input.value = "";
    runCommand(text);
  });
  $("tabActions").addEventListener("click", () => setMode("actions"));
  $("tabChat").addEventListener("click", () => setMode("chat"));
  $("greetingBtn").addEventListener("click", () => openSheet("languageSheet"));
  $("playBtn").addEventListener("click", () => speak(state.lastReply));
  $("copyBtn").addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(state.lastReply);
      toast(state.copy?.copied || "Copied");
    } catch { toast("Clipboard is unavailable."); }
  });
  $("clearChatBtn").addEventListener("click", () => { state.chat = []; renderChat(); });
  $("confirmRow").addEventListener("click", (e) => {
    const reply = e.target.closest("button")?.dataset.reply;
    if (reply) runCommand(reply);
  });
  document.querySelectorAll("[data-close]").forEach((b) => b.addEventListener("click", () => closeSheet(b.dataset.close)));
  document.querySelectorAll(".sheet").forEach((sheet) =>
    sheet.addEventListener("click", (e) => { if (e.target === sheet) closeSheet(sheet.id); }));
  $("sampleChips").addEventListener("click", (e) => {
    const cmd = e.target.closest("button")?.dataset.cmd;
    if (!cmd) return;
    if (state.mode !== "actions") setMode("actions");
    runCommand(cmd);
  });
  document.querySelectorAll(".dpad button").forEach((b) => b.addEventListener("click", () => snake.turn(b.dataset.dir)));
  document.addEventListener("keydown", (e) => {
    const open = document.querySelector(".sheet:not([hidden])");
    if (e.key === "Escape" && open) closeSheet(open.id);
    if (!$("snakeSheet").hidden) {
      const key = { ArrowUp: "up", ArrowDown: "down", ArrowLeft: "left", ArrowRight: "right" }[e.key];
      if (key) { e.preventDefault(); snake.turn(key); }
    }
  });
}

function tickClock() {
  $("clock").textContent = new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

async function init() {
  wire();
  tickClock();
  setInterval(tickClock, 15000);
  try {
    await loadStatus();
    await loadCopy();
    await refreshLists();
  } catch (err) {
    $("responseText").textContent = `Could not reach the Loka AI server: ${err.message}`;
  }
  setInterval(checkDueReminders, 15000);
}

init();
