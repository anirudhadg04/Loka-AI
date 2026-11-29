const state = {
  mode: "action",
  language: "en-IN",
  languages: [],
  ttsEnabled: true,
  listening: false,
  recorder: null,
  recordingChunks: [],
  recordingTimer: null,
  mediaStream: null,
};

const els = {
  clockText: document.getElementById("clockText"),
  keyStatusBadge: document.getElementById("keyStatusBadge"),
  keyStatusText: document.getElementById("keyStatusText"),
  langPickerBtn: document.getElementById("langPickerBtn"),
  currentLangLabel: document.getElementById("currentLangLabel"),
  ttsToggleBtn: document.getElementById("ttsToggleBtn"),
  greetingText: document.getElementById("greetingText"),
  tabActions: document.getElementById("tabActions"),
  tabChat: document.getElementById("tabChat"),
  actionsView: document.getElementById("actionsView"),
  chatView: document.getElementById("chatView"),
  micBtn: document.getElementById("micBtn"),
  micStatusChip: document.getElementById("micStatusChip"),
  audioMeter: document.getElementById("audioMeter"),
  intentBadge: document.getElementById("intentBadge"),
  sourceLabel: document.getElementById("sourceLabel"),
  recognizedLine: document.getElementById("recognizedLine"),
  replyText: document.getElementById("replyText"),
  extraActions: document.getElementById("extraActions"),
  workflowSteps: document.getElementById("workflowSteps"),
  newsContainer: document.getElementById("newsContainer"),
  chatMessages: document.getElementById("chatMessages"),
  clearChatBtn: document.getElementById("clearChatBtn"),
  commandForm: document.getElementById("commandForm"),
  commandInput: document.getElementById("commandInput"),
  notesCount: document.getElementById("notesCount"),
  remindersCount: document.getElementById("remindersCount"),
  notesList: document.getElementById("notesList"),
  remindersList: document.getElementById("remindersList"),
  langList: document.getElementById("langList"),
};

function updateClock() {
  const now = new Date();
  els.clockText.textContent = now.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
}
updateClock();
setInterval(updateClock, 30000);

async function init() {
  try {
    const res = await fetch("/api/health");
    const data = await res.json();
    if (data.api_key_configured) {
      els.keyStatusBadge.classList.add("online");
      els.keyStatusText.textContent = "AI enabled · Sarvam";
    } else {
      els.keyStatusBadge.classList.remove("online");
      els.keyStatusText.textContent = "Local mode";
    }
    state.languages = data.languages || [];
    renderLanguageOptions();
    updateGreeting();
  } catch {
    els.keyStatusText.textContent = "Disconnected";
  }

  await Promise.all([refreshNotes(), refreshReminders()]);
}

function renderLanguageOptions() {
  els.langList.innerHTML = "";
  state.languages.forEach((lang) => {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `lang-option ${lang.code === state.language ? "active" : ""}`;
    btn.innerHTML = `<strong>${lang.name}</strong><small>${lang.native}</small>`;
    btn.onclick = () => {
      state.language = lang.code;
      els.currentLangLabel.textContent = lang.name;
      updateGreeting();
      renderLanguageOptions();
      closeSheet("langSheet");
    };
    els.langList.appendChild(btn);
  });
}

function updateGreeting() {
  const found = state.languages.find((l) => l.code === state.language);
  if (found) {
    els.greetingText.textContent = found.greeting;
    els.currentLangLabel.textContent = found.name;
  }
}

function setMode(mode) {
  state.mode = mode;
  els.tabActions.classList.toggle("active", mode === "action");
  els.tabChat.classList.toggle("active", mode === "chat");
  els.actionsView.classList.toggle("hidden", mode !== "action");
  els.chatView.classList.toggle("hidden", mode !== "chat");
}

function speakReply(text) {
  if (!state.ttsEnabled || !("speechSynthesis" in window) || !text) return;
  try {
    window.speechSynthesis.cancel();
    const utter = new SpeechSynthesisUtterance(text);
    utter.lang = state.language;
    window.speechSynthesis.speak(utter);
  } catch {
    // Ignore browser TTS restrictions
  }
}

async function runCommand(text) {
  const trimmed = text.trim();
  if (!trimmed) return;

  els.micStatusChip.textContent = "Processing…";
  els.recognizedLine.textContent = `“${trimmed}”`;
  els.recognizedLine.classList.remove("hidden");

  if (state.mode === "chat") {
    appendChat("user", trimmed);
  }

  try {
    const res = await fetch("/api/command", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        text: trimmed,
        language: state.language,
        mode: state.mode,
      }),
    });
    const data = await res.json();
    renderResponse(data);
    speakReply(data.reply);

    if (state.mode === "chat") {
      appendChat("assistant", data.reply);
    }
    if (data.refresh === "notes" || data.refresh === "both") await refreshNotes();
    if (data.refresh === "reminders" || data.refresh === "both") await refreshReminders();
    if (data.action === "open_snake") openSnake();
    if (data.action === "open_notes") openSheet("notesSheet");
    if (data.action === "open_reminders") openSheet("remindersSheet");
    if (Array.isArray(data.steps)) renderWorkflow(data.steps);
  } catch {
    els.replyText.textContent = "Unable to reach Loka AI server.";
  } finally {
    if (!state.listening) {
      els.micStatusChip.textContent = "Tap orb to speak";
    }
  }
}

function renderResponse(data) {
  els.intentBadge.textContent = data.intent || "Loka";
  els.intentBadge.className = "badge";
  if (data.key_not_set) els.intentBadge.classList.add("warn");
  if (data.safety_level === "EMERGENCY") els.intentBadge.classList.add("danger");

  els.sourceLabel.textContent = data.source || "offline";
  els.replyText.textContent = data.reply || "";
  els.workflowSteps.classList.add("hidden");
  els.workflowSteps.replaceChildren();

  els.extraActions.innerHTML = "";
  if (data.maps_url) {
    const link = document.createElement("a");
    link.href = data.maps_url;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.className = "action-link";
    link.textContent = data.maps_label || "Open Google Maps ↗";
    els.extraActions.appendChild(link);
  }
  (data.extra_actions || []).forEach((action) => {
    if (!action.url || !/^https?:\/\//i.test(action.url)) return;
    const link = document.createElement("a");
    link.href = action.url;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.className = "action-link";
    link.textContent = action.label || "Open page";
    els.extraActions.appendChild(link);
  });

  els.newsContainer.innerHTML = "";
  if (data.news && Array.isArray(data.news.items) && data.news.items.length > 0) {
    els.newsContainer.classList.remove("hidden");
    data.news.items.forEach((item) => {
      const a = document.createElement("a");
      a.className = "news-item";
      a.href = item.link || "#";
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.textContent = item.title;
      const meta = document.createElement("span");
      meta.className = "news-source";
      meta.textContent = `${item.source} · ${item.published}`;
      a.appendChild(meta);
      els.newsContainer.appendChild(a);
    });
  } else {
    els.newsContainer.classList.add("hidden");
  }
}

function renderWorkflow(steps) {
  if (!Array.isArray(steps) || !steps.length) return;
  steps.forEach((step) => {
    const item = document.createElement("li");
    item.textContent = step.label || "Continue the requested task";
    els.workflowSteps.appendChild(item);
  });
  els.workflowSteps.classList.remove("hidden");
}

function appendChat(role, text) {
  const div = document.createElement("div");
  div.className = `chat-bubble ${role}`;
  div.textContent = text;
  els.chatMessages.appendChild(div);
  els.chatMessages.scrollTop = els.chatMessages.scrollHeight;
}

async function refreshNotes() {
  const res = await fetch("/api/notes");
  const data = await res.json();
  const notes = data.notes || [];
  els.notesCount.textContent = String(notes.length);
  els.notesList.innerHTML = "";
  if (!notes.length) {
    els.notesList.innerHTML = '<li class="sheet-item"><span>No notes yet.</span></li>';
    return;
  }
  notes.forEach((n) => {
    const li = document.createElement("li");
    li.className = "sheet-item";
    const span = document.createElement("span");
    span.textContent = n.content;
    const del = document.createElement("button");
    del.className = "del-btn";
    del.textContent = "Delete";
    del.onclick = async () => {
      await fetch(`/api/notes/${n.id}`, { method: "DELETE" });
      refreshNotes();
    };
    li.append(span, del);
    els.notesList.appendChild(li);
  });
}

async function refreshReminders() {
  const res = await fetch("/api/reminders");
  const data = await res.json();
  const rems = data.reminders || [];
  els.remindersCount.textContent = String(rems.length);
  els.remindersList.innerHTML = "";
  if (!rems.length) {
    els.remindersList.innerHTML = '<li class="sheet-item"><span>No reminders yet.</span></li>';
    return;
  }
  rems.forEach((r) => {
    const li = document.createElement("li");
    li.className = "sheet-item";
    const left = document.createElement("div");
    left.textContent = r.title;
    const small = document.createElement("small");
    small.textContent = r.due_hint;
    left.appendChild(small);
    const del = document.createElement("button");
    del.className = "del-btn";
    del.textContent = "Delete";
    del.onclick = async () => {
      await fetch(`/api/reminders/${r.id}`, { method: "DELETE" });
      refreshReminders();
    };
    li.append(left, del);
    els.remindersList.appendChild(li);
  });
}

function stopListeningUI() {
  state.listening = false;
  els.micBtn.classList.remove("listening");
  els.audioMeter.classList.add("hidden");
  if (state.mediaStream) {
    state.mediaStream.getTracks().forEach((t) => t.stop());
    state.mediaStream = null;
  }
  if (state.recordingTimer) {
    clearTimeout(state.recordingTimer);
    state.recordingTimer = null;
  }
  state.recorder = null;
}

async function startVoiceCapture() {
  if (state.listening) {
    stopRecording();
    return;
  }

  if (!window.isSecureContext || !navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) {
    els.micStatusChip.textContent = "Microphone capture needs localhost or HTTPS and a supported browser.";
    return;
  }

  try {
    state.mediaStream = await navigator.mediaDevices.getUserMedia({
      audio: { echoCancellation: true, noiseSuppression: true, channelCount: 1 },
    });
    const candidates = ["audio/webm;codecs=opus", "audio/ogg;codecs=opus", "audio/webm"];
    const mimeType = candidates.find((type) => MediaRecorder.isTypeSupported(type));
    state.recorder = mimeType
      ? new MediaRecorder(state.mediaStream, { mimeType })
      : new MediaRecorder(state.mediaStream);
    state.recordingChunks = [];
    state.recorder.ondataavailable = (event) => {
      if (event.data?.size) state.recordingChunks.push(event.data);
    };
    state.recorder.onerror = () => {
      stopListeningUI();
      els.micStatusChip.textContent = "Audio capture failed. Check microphone access and retry.";
    };
    state.recorder.onstop = uploadRecording;
    state.recorder.start(250);
    state.listening = true;
    els.micBtn.classList.add("listening");
    els.audioMeter.classList.remove("hidden");
    els.micStatusChip.textContent = "Listening… tap the orb when you’re done (max 28 seconds)";
    state.recordingTimer = setTimeout(stopRecording, 28_000);
  } catch (error) {
    stopListeningUI();
    const blocked = error?.name === "NotAllowedError" || error?.name === "SecurityError";
    els.micStatusChip.textContent = blocked
      ? "Microphone permission is blocked. Allow it in your browser site settings."
      : "Could not start microphone capture. Check that a microphone is connected.";
  }
}

function stopRecording() {
  if (!state.recorder || state.recorder.state === "inactive") {
    stopListeningUI();
    return;
  }
  state.listening = false;
  els.micBtn.classList.remove("listening");
  els.audioMeter.classList.add("hidden");
  els.micStatusChip.textContent = "Transcribing your recording…";
  state.recorder.stop();
}

async function uploadRecording() {
  const recorder = state.recorder;
  const blob = new Blob(state.recordingChunks, { type: recorder?.mimeType || "audio/webm" });
  const mime = blob.type.toLowerCase();
  const extension = mime.includes("ogg") ? "ogg" : mime.includes("wav") ? "wav" : "webm";
  stopListeningUI();
  state.recordingChunks = [];
  if (!blob.size) {
    els.micStatusChip.textContent = "No audio was captured. Tap the orb and try again.";
    return;
  }
  try {
    const form = new FormData();
    form.append("file", blob, `loka-recording.${extension}`);
    form.append("language", state.language);
    const response = await fetch("/api/transcribe", { method: "POST", body: form });
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || "Speech transcription failed.");
    const transcript = (data.transcript || "").trim();
    if (!transcript) throw new Error("No speech detected. Try speaking a little closer to the microphone.");
    els.recognizedLine.textContent = `“${transcript}”`;
    els.recognizedLine.classList.remove("hidden");
    await runCommand(transcript);
  } catch (error) {
    els.micStatusChip.textContent = error.message || "Speech transcription failed. You can type your command instead.";
  }
}

function openSheet(id) {
  document.getElementById(id).classList.remove("hidden");
}

function closeSheet(id) {
  document.getElementById(id).classList.add("hidden");
}

// Event Listeners
els.micBtn.addEventListener("click", startVoiceCapture);
els.tabActions.addEventListener("click", () => setMode("action"));
els.tabChat.addEventListener("click", () => setMode("chat"));
els.langPickerBtn.addEventListener("click", () => openSheet("langSheet"));
els.ttsToggleBtn.addEventListener("click", () => {
  state.ttsEnabled = !state.ttsEnabled;
  els.ttsToggleBtn.classList.toggle("active", state.ttsEnabled);
  els.ttsToggleBtn.textContent = state.ttsEnabled ? "🔊" : "🔇";
});
els.clearChatBtn.addEventListener("click", () => {
  els.chatMessages.innerHTML = "";
});

els.commandForm.addEventListener("submit", (e) => {
  e.preventDefault();
  const val = els.commandInput.value;
  els.commandInput.value = "";
  runCommand(val);
});

document.querySelectorAll(".chip").forEach((btn) => {
  btn.addEventListener("click", () => {
    runCommand(btn.getAttribute("data-cmd") || "");
  });
});

document.getElementById("openNotesBtn").addEventListener("click", () => openSheet("notesSheet"));
document.getElementById("openRemindersBtn").addEventListener("click", () => openSheet("remindersSheet"));
document.getElementById("quickNewsBtn").addEventListener("click", () => runCommand("News in India"));

document.querySelectorAll(".close-sheet").forEach((btn) => {
  btn.addEventListener("click", () => closeSheet(btn.getAttribute("data-sheet")));
});

document.getElementById("addNoteForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const input = document.getElementById("newNoteInput");
  const content = input.value.trim();
  if (!content) return;
  input.value = "";
  await fetch("/api/notes", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ content }),
  });
  refreshNotes();
});

document.getElementById("addReminderForm").addEventListener("submit", async (e) => {
  e.preventDefault();
  const input = document.getElementById("newReminderInput");
  const title = input.value.trim();
  if (!title) return;
  input.value = "";
  await fetch("/api/reminders", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ title, due_hint: "Saved locally" }),
  });
  refreshReminders();
});

// Snake Game
let snakeTimer = null;
let snake = [{ x: 8, y: 8 }];
let dir = { x: 1, y: 0 };
let food = { x: 12, y: 8 };
let score = 0;

function openSnake() {
  openSheet("snakeSheet");
  snake = [{ x: 8, y: 8 }];
  dir = { x: 1, y: 0 };
  food = { x: 12, y: 8 };
  score = 0;
  document.getElementById("snakeScore").textContent = "0";
  document.getElementById("snakeBest").textContent = localStorage.getItem("loka_snake_best") || "0";
  if (snakeTimer) clearInterval(snakeTimer);
  snakeTimer = setInterval(tickSnake, 140);
}

function closeSnake() {
  closeSheet("snakeSheet");
  if (snakeTimer) {
    clearInterval(snakeTimer);
    snakeTimer = null;
  }
}

function setSnakeDir(name) {
  if (name === "UP" && dir.y !== 1) dir = { x: 0, y: -1 };
  if (name === "DOWN" && dir.y !== -1) dir = { x: 0, y: 1 };
  if (name === "LEFT" && dir.x !== 1) dir = { x: -1, y: 0 };
  if (name === "RIGHT" && dir.x !== -1) dir = { x: 1, y: 0 };
}

function tickSnake() {
  const grid = 16;
  const cell = 18;
  const head = { x: (snake[0].x + dir.x + grid) % grid, y: (snake[0].y + dir.y + grid) % grid };
  if (snake.some((s) => s.x === head.x && s.y === head.y)) {
    snake = [{ x: 8, y: 8 }];
    score = 0;
    document.getElementById("snakeScore").textContent = "0";
  } else {
    snake.unshift(head);
    if (head.x === food.x && head.y === food.y) {
      score += 1;
      document.getElementById("snakeScore").textContent = String(score);
      const best = Math.max(score, Number(localStorage.getItem("loka_snake_best") || "0"));
      localStorage.setItem("loka_snake_best", String(best));
      document.getElementById("snakeBest").textContent = String(best);
      food = { x: Math.floor(Math.random() * grid), y: Math.floor(Math.random() * grid) };
    } else {
      snake.pop();
    }
  }
  const ctx = document.getElementById("snakeCanvas").getContext("2d");
  ctx.fillStyle = "#080B1B";
  ctx.fillRect(0, 0, 288, 288);
  ctx.fillStyle = "#58C7F7";
  ctx.fillRect(food.x * cell + 2, food.y * cell + 2, cell - 4, cell - 4);
  snake.forEach((seg, idx) => {
    ctx.fillStyle = idx === 0 ? "#856BFA" : "#A995FF";
    ctx.fillRect(seg.x * cell + 2, seg.y * cell + 2, cell - 4, cell - 4);
  });
}

document.getElementById("openSnakeBtn").addEventListener("click", openSnake);
document.getElementById("closeSnakeBtn").addEventListener("click", closeSnake);
document.querySelectorAll(".dpad").forEach((b) => {
  b.addEventListener("click", () => setSnakeDir(b.getAttribute("data-dir")));
});
window.addEventListener("keydown", (e) => {
  if (document.getElementById("snakeSheet").classList.contains("hidden")) return;
  if (e.key === "ArrowUp") setSnakeDir("UP");
  if (e.key === "ArrowDown") setSnakeDir("DOWN");
  if (e.key === "ArrowLeft") setSnakeDir("LEFT");
  if (e.key === "ArrowRight") setSnakeDir("RIGHT");
});

init();
