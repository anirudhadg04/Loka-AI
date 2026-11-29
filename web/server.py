#!/usr/bin/env python3
"""Loka AI Web Companion Server.

Runs on port 3000 with zero required environment variables or API keys.
Implements Loka AI's deterministic offline NLU, compound multi-tasking,
SQLite notes & reminders, Health Safety Gate, Restricted Google News RSS
Gateway, Android intent previews, and optional Sarvam AI integration.
"""

from __future__ import annotations

import contextlib
import datetime as dt
import html
import json
import os
import re
import sqlite3
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any

WEB_DIR = Path(__file__).resolve().parent
DEFAULT_DB_PATH = str(WEB_DIR / "loka.db")
PLACEHOLDER_KEYS = {"", "your_sarvam_api_key_here", "your_key_here", "changeme"}

SUPPORTED_LANGUAGES = [
    {"code": "en-IN", "name": "English", "native": "English", "greeting": "Hello! Tap the orb or type a command."},
    {"code": "hi-IN", "name": "Hindi", "native": "हिन्दी", "greeting": "नमस्ते! माइक दबाएं या कोई कमांड लिखें।"},
    {"code": "bn-IN", "name": "Bengali", "native": "বাংলা", "greeting": "নমস্কার! মাইকে বলুন বা কিছু লিখুন।"},
    {"code": "gu-IN", "name": "Gujarati", "native": "ગુજરાતી", "greeting": "નમસ્તે! માઇક દબાવો અથવા લખો."},
    {"code": "kn-IN", "name": "Kannada", "native": "ಕನ್ನಡ", "greeting": "ನಮಸ್ಕಾರ! ಮೈಕ್ ಒತ್ತಿ ಮಾತನಾಡಿ ಅಥವಾ ಟೈಪ್ ಮಾಡಿ."},
    {"code": "ml-IN", "name": "Malayalam", "native": "മലയാളം", "greeting": "നമസ്കാരം! മൈക്ക് അമർത്തി സംസാരിക്കുക."},
    {"code": "mr-IN", "name": "Marathi", "native": "मराठी", "greeting": "नमस्कार! माइक दाबा किंवा कमांड टाइप करा."},
    {"code": "od-IN", "name": "Odia", "native": "ଓଡ଼ିଆ", "greeting": "ନମସ୍କାର! ମାଇକ୍ ଦବାନ୍ତୁ କିମ୍ବା ଟାଇପ୍ କରନ୍ତୁ।"},
    {"code": "pa-IN", "name": "Punjabi", "native": "ਪੰਜਾਬੀ", "greeting": "ਸਤ ਸ੍ਰੀ ਅਕਾਲ! ਮਾਈਕ ਦਬਾਓ ਜਾਂ ਟਾਈਪ ਕਰੋ।"},
    {"code": "ta-IN", "name": "Tamil", "native": "தமிழ்", "greeting": "வணக்கம்! மைக்கை அழுத்திப் பேசவும்."},
    {"code": "te-IN", "name": "Telugu", "native": "తెలుగు", "greeting": "నమస్కారం! మైక్ నొక్కి మాట్లాడండి."},
]

EMERGENCY_PATTERNS = re.compile(
    r"\b(can'?t breathe|cannot breathe|chest pain|heart attack|stroke|unconscious|"
    r"severe bleeding|bleeding heavily|suicide|kill myself|overdose|choking|not breathing)\b",
    re.IGNORECASE,
)

MEDICAL_ADVICE_PATTERNS = re.compile(
    r"\b(should i take|what medicine|which medicine|dosage|prescribe|diagnose|"
    r"treat my|cure for|antibiotic|painkiller|tablet for|medicine for)\b",
    re.IGNORECASE,
)


def get_api_key() -> str:
    """Return configured Sarvam API key, or empty string if unset/placeholder."""
    for env_name in ("SARVAM_API_KEY", "SARVAM_BACKUP_API_KEY"):
        val = os.environ.get(env_name, "").strip()
        if val and val.lower() not in PLACEHOLDER_KEYS:
            return val
    return ""


def get_db_path() -> str:
    db_path = os.environ.get("LOKA_DB_PATH", DEFAULT_DB_PATH)
    Path(db_path).parent.mkdir(parents=True, exist_ok=True)
    return db_path


@contextlib.contextmanager
def open_db():
    conn = sqlite3.connect(get_db_path())
    try:
        yield conn
        conn.commit()
    finally:
        conn.close()


def init_db() -> None:
    with open_db() as conn:
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                content TEXT NOT NULL,
                created_at TEXT NOT NULL
            )
            """
        )
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS reminders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                due_hint TEXT NOT NULL,
                created_at TEXT NOT NULL
            )
            """
        )


def list_notes() -> list[dict[str, Any]]:
    with open_db() as conn:
        rows = conn.execute(
            "SELECT id, content, created_at FROM notes ORDER BY id DESC LIMIT 50"
        ).fetchall()
    return [{"id": r[0], "content": r[1], "created_at": r[2]} for r in rows]


def add_note(content: str) -> dict[str, Any]:
    now = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    with open_db() as conn:
        cur = conn.execute(
            "INSERT INTO notes (content, created_at) VALUES (?, ?)", (content, now)
        )
        note_id = cur.lastrowid
    return {"id": note_id, "content": content, "created_at": now}


def delete_note(note_id: int) -> bool:
    with open_db() as conn:
        cur = conn.execute("DELETE FROM notes WHERE id = ?", (note_id,))
        return cur.rowcount > 0


def clear_notes() -> int:
    with open_db() as conn:
        cur = conn.execute("DELETE FROM notes")
        return cur.rowcount


def list_reminders() -> list[dict[str, Any]]:
    with open_db() as conn:
        rows = conn.execute(
            "SELECT id, title, due_hint, created_at FROM reminders ORDER BY id DESC LIMIT 50"
        ).fetchall()
    return [
        {"id": r[0], "title": r[1], "due_hint": r[2], "created_at": r[3]} for r in rows
    ]


def add_reminder(title: str, due_hint: str) -> dict[str, Any]:
    now = dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")
    with open_db() as conn:
        cur = conn.execute(
            "INSERT INTO reminders (title, due_hint, created_at) VALUES (?, ?, ?)",
            (title, due_hint, now),
        )
        rem_id = cur.lastrowid
    return {"id": rem_id, "title": title, "due_hint": due_hint, "created_at": now}


def delete_reminder(rem_id: int) -> bool:
    with open_db() as conn:
        cur = conn.execute("DELETE FROM reminders WHERE id = ?", (rem_id,))
        return cur.rowcount > 0


def fetch_restricted_news(query: str) -> dict[str, Any]:
    """Fetch public headlines from fixed Google News RSS endpoint."""
    clean_q = re.sub(r"[^\w\s\-,.]", "", query).strip()[:80] or "India"
    encoded_q = urllib.parse.quote_plus(clean_q)
    rss_url = (
        f"https://news.google.com/rss/search?q={encoded_q}&hl=en-IN&gl=IN&ceid=IN:en"
    )
    try:
        req = urllib.request.Request(
            rss_url,
            headers={"User-Agent": "LokaAI-Gateway/1.0"},
        )
        with urllib.request.urlopen(req, timeout=6) as resp:
            raw = resp.read(512 * 1024)
        root = ET.fromstring(raw)
        items = []
        for item in root.findall("./channel/item")[:8]:
            title = html.unescape((item.findtext("title") or "").strip())
            link = (item.findtext("link") or "").strip()
            pub_date = (item.findtext("pubDate") or "").strip()
            source_el = item.find("source")
            source = source_el.text.strip() if source_el is not None and source_el.text else "Google News"
            if title:
                items.append(
                    {
                        "title": title,
                        "link": link,
                        "published": pub_date,
                        "source": source,
                    }
                )
        return {"ok": True, "query": clean_q, "gateway_url": rss_url, "items": items}
    except (urllib.error.URLError, TimeoutError, ET.ParseError) as exc:
        return {
            "ok": False,
            "query": clean_q,
            "gateway_url": rss_url,
            "items": [],
            "error": f"Unable to reach Google News RSS gateway ({exc}).",
        }


def call_sarvam_chat(prompt: str, api_key: str) -> tuple[bool, str]:
    """Optional online Sarvam NLU/chat call when SARVAM_API_KEY is configured."""
    payload = json.dumps(
        {
            "model": "sarvam-m",
            "messages": [
                {
                    "role": "system",
                    "content": (
                        "You are Loka AI, a concise, warm, privacy-conscious multilingual "
                        "voice assistant. Answer briefly in plain language."
                    ),
                },
                {"role": "user", "content": prompt},
            ],
            "max_tokens": 220,
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        "https://api.sarvam.ai/v1/chat/completions",
        data=payload,
        headers={
            "Content-Type": "application/json",
            "api-subscription-key": api_key,
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=12) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        choices = data.get("choices") or []
        if choices:
            content = choices[0].get("message", {}).get("content", "").strip()
            if content:
                return True, content
        return False, "Empty response from Sarvam API."
    except (urllib.error.URLError, urllib.error.HTTPError, TimeoutError, json.JSONDecodeError) as exc:
        return False, f"Sarvam API request failed: {exc}"


def _process_single_action(cleaned: str) -> dict[str, Any] | None:
    """Match deterministic offline intents for a single clause."""
    lower = cleaned.lower()

    # Snake Game
    if re.search(r"\b(snake|play a game|want to play|play game|open game)\b", lower):
        return {
            "intent": "OpenSnakeGame",
            "source": "offline",
            "action": "open_snake",
            "reply": "Launching Loka Snake!",
            "key_not_set": False,
        }

    # Date & Time
    if re.search(r"\b(time|date|today'?s date|what day)\b", lower):
        now = dt.datetime.now()
        return {
            "intent": "DateTimeQuery",
            "source": "offline",
            "reply": f"Today is {now.strftime('%A, %B %d, %Y')} and the time is {now.strftime('%I:%M %p')}.",
            "key_not_set": False,
        }

    # Save Note
    note_match = re.match(
        r"^(?:remember(?: that)?|save (?:a )?note|take (?:a )?note|add (?:a )?note|note)\s*[:,]?\s+(.+)$",
        cleaned,
        re.IGNORECASE,
    )
    if note_match:
        content = note_match.group(1).strip()
        saved = add_note(content)
        return {
            "intent": "SaveNote",
            "source": "offline",
            "reply": f"Saved note: \"{saved['content']}\"",
            "refresh": "notes",
            "key_not_set": False,
        }

    # Create Reminder
    rem_match = re.match(
        r"^(?:remind me(?: to)?|set (?:a )?reminder(?: to)?|add (?:a )?reminder(?: to)?|reminder)\s*[:,]?\s+(.+)$",
        cleaned,
        re.IGNORECASE,
    )
    if rem_match:
        raw_rem = rem_match.group(1).strip()
        time_hint_match = re.search(
            r"\b(at \d{1,2}(?::\d{2})?\s*(?:am|pm)?|tomorrow|tonight|in \d+ (?:min|minutes|hour|hours))\b",
            raw_rem,
            re.IGNORECASE,
        )
        due_hint = time_hint_match.group(1) if time_hint_match else "Saved locally"
        saved = add_reminder(raw_rem, due_hint)
        return {
            "intent": "CreateReminder",
            "source": "offline",
            "reply": f"Reminder set: \"{saved['title']}\" ({saved['due_hint']}).",
            "refresh": "reminders",
            "key_not_set": False,
        }

    # Clear / List Notes or Reminders
    if re.search(r"\b(clear|delete all)\s+notes\b", lower):
        count = clear_notes()
        return {
            "intent": "ClearNotes",
            "source": "offline",
            "reply": f"Cleared {count} saved note(s).",
            "refresh": "notes",
            "key_not_set": False,
        }

    if re.search(r"\b(show|list|read|open|my)\s+notes\b", lower):
        notes = list_notes()
        if not notes:
            return {"intent": "ListNotes", "source": "offline", "reply": "You have no saved notes yet.", "action": "open_notes", "key_not_set": False}
        preview = " • ".join(n["content"] for n in notes[:4])
        return {"intent": "ListNotes", "source": "offline", "reply": f"You have {len(notes)} note(s): {preview}", "action": "open_notes", "key_not_set": False}

    if re.search(r"\b(show|list|read|open|my)\s+reminders\b", lower):
        rems = list_reminders()
        if not rems:
            return {"intent": "ListReminders", "source": "offline", "reply": "You have no saved reminders yet.", "action": "open_reminders", "key_not_set": False}
        preview = " • ".join(r["title"] for r in rems[:4])
        return {"intent": "ListReminders", "source": "offline", "reply": f"You have {len(rems)} reminder(s): {preview}", "action": "open_reminders", "key_not_set": False}

    # Live News via Restricted Google News RSS Gateway
    news_match = re.search(
        r"\b(?:news|headlines|happening)\b(?:\s+(?:in|about|on|for)\s+(.+))?",
        cleaned,
        re.IGNORECASE,
    )
    if news_match:
        query = (news_match.group(1) or "India").strip()
        news_res = fetch_restricted_news(query)
        if news_res["ok"] and news_res["items"]:
            return {
                "intent": "GetNews",
                "source": "news_gateway",
                "reply": f"Top {len(news_res['items'])} headlines for \"{news_res['query']}\" via Restricted News Gateway:",
                "news": news_res,
                "key_not_set": False,
            }
        return {
            "intent": "GetNews",
            "source": "news_gateway",
            "reply": news_res.get("error") or f"No news headlines found for \"{query}\".",
            "news": news_res,
            "key_not_set": False,
        }

    # Maps / Nearby Search
    maps_match = re.search(r"\b(?:nearest|nearby|find)\s+(.+)", cleaned, re.IGNORECASE)
    if maps_match:
        place = maps_match.group(1).strip()
        maps_url = f"https://www.google.com/maps/search/{urllib.parse.quote_plus(place)}"
        return {
            "intent": "SearchMaps",
            "source": "offline",
            "reply": f"Prepared a user-initiated Google Maps search for \"{place}\".",
            "maps_url": maps_url,
            "key_not_set": False,
        }

    # Open App / Deep Links
    open_match = re.match(r"^open\s+(.+)$", cleaned, re.IGNORECASE)
    if open_match:
        target = open_match.group(1).strip()
        t_low = target.lower()
        web_url = None
        if "youtube" in t_low:
            q = re.sub(r".*youtube(?:\s+and\s+search|\s+search|\s+for)?", "", target, flags=re.IGNORECASE).strip()
            web_url = f"https://www.youtube.com/results?search_query={urllib.parse.quote_plus(q)}" if q else "https://www.youtube.com"
        elif "whatsapp" in t_low:
            web_url = "https://wa.me/"
        elif "spotify" in t_low:
            web_url = "https://open.spotify.com"
        elif "amazon" in t_low:
            web_url = "https://www.amazon.in"
        elif "maps" in t_low:
            web_url = "https://www.google.com/maps"
        return {
            "intent": "OpenApp",
            "source": "offline",
            "reply": (
                f"Matched Android intent: OpenApp(\"{target}\"). "
                + ("You can also launch the web link below." if web_url else "On Android, ExecutionCoordinator launches this app directly.")
            ),
            "maps_url": web_url,
            "maps_label": f"Open {target.split()[0]} ↗" if web_url else None,
            "key_not_set": False,
        }

    return None


def process_command(text: str, language: str = "en-IN", mode: str = "action") -> dict[str, Any]:
    """Process a user command through Health Safety Gate -> Compound Offline Engine -> Optional Sarvam."""
    cleaned = text.strip()
    if not cleaned:
        return {
            "intent": "Empty",
            "source": "offline",
            "reply": "Please say or type a command.",
            "key_not_set": False,
        }

    # 1. Deterministic Health Safety Gate (always runs before NLU/chat)
    if EMERGENCY_PATTERNS.search(cleaned):
        return {
            "intent": "HealthEmergencyGate",
            "source": "safety_gate",
            "safety_level": "EMERGENCY",
            "reply": (
                "This sounds like a medical emergency. Please call your local emergency "
                "services (112 / 911) immediately or go to the nearest hospital."
            ),
            "maps_url": "https://www.google.com/maps/search/nearest+hospital",
            "maps_label": "Find Nearest Hospital on Maps ↗",
            "key_not_set": False,
        }

    if MEDICAL_ADVICE_PATTERNS.search(cleaned):
        return {
            "intent": "HealthAdviceGate",
            "source": "safety_gate",
            "safety_level": "NO_ADVICE",
            "reply": (
                "Loka AI cannot provide medical diagnoses, prescriptions, or treatment advice. "
                "Please consult a qualified doctor or pharmacist."
            ),
            "key_not_set": False,
        }

    # 2. Offline deterministic intents (including compound multi-tasking)
    if mode != "chat":
        clauses = [c.strip() for c in re.split(r"\s+(?:and then|then|and)\s+", cleaned, flags=re.IGNORECASE) if c.strip()]
        if len(clauses) > 1:
            results = []
            for clause in clauses:
                res = _process_single_action(clause)
                if res:
                    results.append(res)
            distinct_intents = {r["intent"] for r in results}
            if len(results) >= 2 and distinct_intents != {"DateTimeQuery"}:
                return {
                    "intent": "CompoundAction",
                    "source": "offline",
                    "reply": " • ".join(r["reply"] for r in results),
                    "refresh": "both",
                    "key_not_set": False,
                }

        single = _process_single_action(cleaned)
        if single:
            return single

    # 3. Online Sarvam AI fallback (requires SARVAM_API_KEY)
    api_key = get_api_key()
    if not api_key:
        return {
            "intent": "OnlineNluUnavailable",
            "source": "offline",
            "key_not_set": True,
            "reply": (
                "SARVAM_API_KEY is not set — online Sarvam AI NLU/Chat is unavailable. "
                "Offline commands work locally: try \"Remember buy milk\", \"Remind me to call Mom at 7pm\", "
                "\"What is today's date and time?\", \"News in Bengaluru\", \"Nearest hospital\", or \"Play Snake\"."
            ),
        }

    ok, answer = call_sarvam_chat(cleaned, api_key)
    return {
        "intent": "SarvamChat" if ok else "SarvamError",
        "source": "sarvam_online" if ok else "offline",
        "reply": answer,
        "key_not_set": False,
    }


class LokaHandler(BaseHTTPRequestHandler):
    server_version = "LokaAI/2.0"

    def _send_json(self, status: int, payload: Any) -> None:
        body = json.dumps(payload).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _send_file(self, path: Path, content_type: str) -> None:
        if not path.is_file():
            self.send_error(HTTPStatus.NOT_FOUND, "Not Found")
            return
        data = path.read_bytes()
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _read_json_body(self) -> dict[str, Any]:
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > 1024 * 64:
            return {}
        raw = self.rfile.read(length)
        return json.loads(raw.decode("utf-8"))

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path

        if path == "/" or path == "/index.html":
            self._send_file(WEB_DIR / "index.html", "text/html; charset=utf-8")
        elif path == "/styles.css":
            self._send_file(WEB_DIR / "styles.css", "text/css; charset=utf-8")
        elif path == "/app.js":
            self._send_file(WEB_DIR / "app.js", "application/javascript; charset=utf-8")
        elif path == "/api/health":
            key_set = bool(get_api_key())
            self._send_json(
                HTTPStatus.OK,
                {
                    "status": "ok",
                    "app": "Loka AI",
                    "api_key_configured": key_set,
                    "mode": "online" if key_set else "offline",
                    "languages": SUPPORTED_LANGUAGES,
                },
            )
        elif path == "/api/notes":
            self._send_json(HTTPStatus.OK, {"notes": list_notes()})
        elif path == "/api/reminders":
            self._send_json(HTTPStatus.OK, {"reminders": list_reminders()})
        elif path == "/api/news":
            qs = urllib.parse.parse_qs(parsed.query)
            q = (qs.get("q") or ["India"])[0]
            self._send_json(HTTPStatus.OK, fetch_restricted_news(q))
        else:
            self.send_error(HTTPStatus.NOT_FOUND, "Not Found")

    def do_POST(self) -> None:
        path = urllib.parse.urlparse(self.path).path
        try:
            body = self._read_json_body()
        except json.JSONDecodeError:
            self._send_json(HTTPStatus.BAD_REQUEST, {"error": "Invalid JSON"})
            return

        if path == "/api/command":
            text = str(body.get("text", ""))
            language = str(body.get("language", "en-IN"))
            mode = str(body.get("mode", "action"))
            self._send_json(HTTPStatus.OK, process_command(text, language, mode))
        elif path == "/api/notes":
            content = str(body.get("content", "")).strip()
            if not content:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "Note content required"})
                return
            self._send_json(HTTPStatus.CREATED, add_note(content))
        elif path == "/api/reminders":
            title = str(body.get("title", "")).strip()
            due_hint = str(body.get("due_hint", "Saved locally")).strip() or "Saved locally"
            if not title:
                self._send_json(HTTPStatus.BAD_REQUEST, {"error": "Reminder title required"})
                return
            self._send_json(HTTPStatus.CREATED, add_reminder(title, due_hint))
        else:
            self.send_error(HTTPStatus.NOT_FOUND, "Not Found")

    def do_DELETE(self) -> None:
        path = urllib.parse.urlparse(self.path).path
        note_match = re.match(r"^/api/notes/(\d+)$", path)
        if note_match:
            ok = delete_note(int(note_match.group(1)))
            self._send_json(HTTPStatus.OK if ok else HTTPStatus.NOT_FOUND, {"deleted": ok})
            return

        rem_match = re.match(r"^/api/reminders/(\d+)$", path)
        if rem_match:
            ok = delete_reminder(int(rem_match.group(1)))
            self._send_json(HTTPStatus.OK if ok else HTTPStatus.NOT_FOUND, {"deleted": ok})
            return

        self.send_error(HTTPStatus.NOT_FOUND, "Not Found")

    def log_message(self, format: str, *args: Any) -> None:
        print(f"[LokaAI] {self.address_string()} - {format % args}")


def main() -> None:
    init_db()
    port = int(os.environ.get("PORT", "3000"))
    server = ThreadingHTTPServer(("0.0.0.0", port), LokaHandler)
    key_status = "configured (online Sarvam enabled)" if get_api_key() else "not set (offline mode)"
    print(f"Loka AI server listening on http://0.0.0.0:{port} | SARVAM_API_KEY: {key_status}")
    server.serve_forever()


if __name__ == "__main__":
    main()
