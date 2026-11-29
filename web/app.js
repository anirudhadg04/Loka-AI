const state = {
  mode: "action",
  language: "en-IN",
  languages: [],
  chatHistory: [],
  recognition: null,
  listening: false,
};

const els = {
  keyStatusBadge: document.getElementById("keyStatusBadge"),
  keyStatusText: document.getElementById("keyStatusText"),
  languageSelect: document.getElementById("languageSelect"),
  greetingText: document.getElementById("greetingText"),
  tabActions: document.getElementById("tabActions"),
  tabChat: document.getElementById("tabChat"),
  tabSnake: document.getElementById("tabSnake"),
  micBtn: document.getElementById("micBtn"),
  micStatusChip: document.getElementById("micStatusChip"),
  commandForm: document.getElementById("commandForm"),
  commandInput: document.getElementById("commandInput"),
  intentBadge: document.getElementById("intentBadge"),
  sourceLabel: document.getElementById("sourceLabel"),
  recognizedLine: document.getElementById("recognizedLine"),
  replyText: document.getElementById("replyText"),
  extraActions: document.getElementById("extraActions"),
  newsContainer: document.getElementById("newsContainer"),
  chatPanel: document.getElementById("chatPanel"),
  chatMessages: document.getElementById("chatMessages"),
  clearChatBtn: document.getElementById("clearChatBtn"),
  notesList: document.getElementById("notesList"),
  notesCount: document.getElementById("notesCount"),
  remindersList: document.getElementById("remindersList"),
  remindersCount: document.getElementById("remindersCount"),
  snakeModal: document.getElementById("snakeModal"),
  closeSnakeBtn: document.getElementById("closeSnakeBtn"),
};

async function init() {
  try {
    const res = await fetch("/api/health");
    const data = await res.json();
    if (data.api_key_configured) {
      els.keyStatusBadge.classList.remove("status-offline");
      els.keyStatusText.textContent = "Online Ready · Sarvam AI";
    } else {
      els.keyStatusBadge.classList.add("status-offline");
      els.keyStatusText.textContent = "Offline Mode · SARVAM_API_KEY not set";
    }

    state.languages = data.languages || [];
    els.languageSelect.innerHTML = "";
    state.languages.forEach((lang) => {
      const opt = document.createElement("option");
      opt.value = lang.code;
      opt.textContent = `${lang.name} (${lang.native})`;
      els.languageSelect.appendChild(opt);
    });
    updateGreeting();
  } catch {
    els.keyStatusText.textContent = "Server unreachable";
  }

  await Promise.all([refreshNotes(), refreshReminders()]);
  setupVoice();
}

function updateGreeting() {
  const found = state.languages.find((l) => l.code === state.language);
  if (found) {
    els.greetingText.textContent = found.greeting;
  }
}

function setMode(mode) {
  state.mode = mode;
  els.tabActions.classList.toggle("active", mode === "action");
  els.tabChat.classList.toggle("active", mode === "chat");
  els.chatPanel.classList.toggle("hidden", mode !== "chat");
}

async function runCommand(text) {
  const trimmed = text.trim();
  if (!trimmed) return;

  els.micStatusChip.textContent = "Processing…";
  els.recognizedLine.textContent = `You: "${trimmed}"`;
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

    if (state.mode === "chat") {
      appendChat("assistant", data.reply);
    }
    if (data.refresh === "notes") await refreshNotes();
    if (data.refresh === "reminders") await refreshReminders();
    if (data.action === "open_snake") openSnake();
  } catch {
    els.replyText.textContent = "Unable to reach Loka AI backend.";
  } finally {
    els.micStatusChip.textContent = "Ready";
  }
}

function renderResponse(data) {
  els.intentBadge.textContent = data.intent || "Loka";
  els.intentBadge.className = "badge";
  if (data.key_not_set) els.intentBadge.classList.add("warn");
  if (data.safety_level === "EMERGENCY") els.intentBadge.classList.add("danger");

  els.sourceLabel.textContent = data.source || "offline";
  els.replyText.textContent = data.reply || "";

  els.extraActions.innerHTML = "";
  if (data.maps_url) {
    const link = document.createElement("a");
    link.href = data.maps_url;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.className = "action-link";
    link.textContent = "Open Google Maps Search ↗";
    els.extraActions.appendChild(link);
  }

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
    els.notesList.innerHTML = '<li class="empty-state">No notes yet. Try "Remember buy milk".</li>';
    return;
  }
  notes.forEach((n) => {
    const li = document.createElement("li");
    li.className = "item-row";
    const left = document.createElement("div");
    left.textContent = n.content;
    const del = document.createElement("button");
    del.className = "text-btn";
    del.textContent = "Delete";
    del.onclick = async () => {
      await fetch(`/api/notes/${n.id}`, { method: "DELETE" });
      refreshNotes();
    };
    li.append(left, del);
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
    els.remindersList.innerHTML = '<li class="empty-state">No reminders yet. Try "Remind me at 7pm".</li>';
    return;
  }
  rems.forEach((r) => {
    const li = document.createElement("li");
    li.className = "item-row";
    const left = document.createElement("div");
    left.textContent = r.title;
    const meta = document.createElement("span");
    meta.className = "item-meta";
    meta.textContent = r.due_hint;
    left.appendChild(meta);
    const del = document.createElement("button");
    del.className = "text-btn";
    del.textContent = "Delete";
    del.onclick = async () => {
      await fetch(`/api/reminders/${r.id}`, { method: "DELETE" });
      refreshReminders();
    };
    li.append(left, del);
    els.remindersList.appendChild(li);
  });
}

function setupVoice() {
  const SpeechRecognition = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!SpeechRecognition) {
    els.micBtn.title = "Browser speech recognition unavailable; type a command below";
    return;
  }
  const rec = new SpeechRecognition();
  rec.interimResults = false;
  rec.maxAlternatives = 1;
  rec.onresult = (event) => {
    const transcript = event.results[0][0].transcript;
    els.commandInput.value = transcript;
    runCommand(transcript);
  };
  rec.onerror = () => {
    state.listening = false;
    els.micBtn.classList.remove("listening");
    els.micStatusChip.textContent = "Ready (type or tap mic)";
  };
  rec.onend = () => {
    state.listening = false;
    els.micBtn.classList.remove("listening");
  };
  state.recognition = rec;
}

els.micBtn.addEventListener("click", () => {
  if (!state.recognition) {
    els.commandInput.focus();
    els.micStatusChip.textContent = "Type a command below";
    return;
  }
  if (state.listening) {
    state.recognition.stop();
    return;
  }
  state.recognition.lang = state.language;
  state.listening = true;
  els.micBtn.classList.add("listening");
  els.micStatusChip.textContent = "Listening…";
  state.recognition.start();
});

els.commandForm.addEventListener("submit", (e) => {
  e.preventDefault();
  const val = els.commandInput.value;
  els.commandInput.value = "";
  runCommand(val);
});

els.languageSelect.addEventListener("change", (e) => {
  state.language = e.target.value;
  updateGreeting();
});

els.tabActions.addEventListener("click", () => setMode("action"));
els.tabChat.addEventListener("click", () => setMode("chat"));
els.clearChatBtn.addEventListener("click", () => {
  els.chatMessages.innerHTML = "";
});

document.querySelectorAll(".pill").forEach((btn) => {
  btn.addEventListener("click", () => {
    const cmd = btn.getAttribute("data-cmd") || "";
    runCommand(cmd);
  });
});

// Built-in Snake Game
let snakeTimer = null;
let snake = [{ x: 8, y: 8 }];
let dir = { x: 1, y: 0 };
let food = { x: 12, y: 8 };
let score = 0;

function openSnake() {
  els.snakeModal.classList.remove("hidden");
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
  els.snakeModal.classList.add("hidden");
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
  const head = { x: (snake[0].x + dir.x + 16) % 16, y: (snake[0].y + dir.y + 16) % 16 };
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
      food = { x: Math.floor(Math.random() * 16), y: Math.floor(Math.random() * 16) };
    } else {
      snake.pop();
    }
  }
  const ctx = document.getElementById("snakeCanvas").getContext("2d");
  ctx.fillStyle = "#080B1B";
  ctx.fillRect(0, 0, 320, 320);
  ctx.fillStyle = "#58C7F7";
  ctx.fillRect(food.x * 20 + 2, food.y * 20 + 2, 16, 16);
  snake.forEach((seg, idx) => {
    ctx.fillStyle = idx === 0 ? "#856BFA" : "#A995FF";
    ctx.fillRect(seg.x * 20 + 2, seg.y * 20 + 2, 16, 16);
  });
}

els.tabSnake.addEventListener("click", openSnake);
els.closeSnakeBtn.addEventListener("click", closeSnake);
document.querySelectorAll(".dpad").forEach((b) => {
  b.addEventListener("click", () => setSnakeDir(b.getAttribute("data-dir")));
});
window.addEventListener("keydown", (e) => {
  if (els.snakeModal.classList.contains("hidden")) return;
  if (e.key === "ArrowUp") setSnakeDir("UP");
  if (e.key === "ArrowDown") setSnakeDir("DOWN");
  if (e.key === "ArrowLeft") setSnakeDir("LEFT");
  if (e.key === "ArrowRight") setSnakeDir("RIGHT");
});

init();
