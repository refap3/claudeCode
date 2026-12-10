"""Minimal desktop chat GUI for a local Ollama server (tkinter, stdlib only)."""

import json
import queue
import threading
import tkinter as tk
import urllib.request
from tkinter import ttk, messagebox

OLLAMA_URL = "http://127.0.0.1:11434"
DEFAULT_MODEL = "gemma4:12b"


def list_models():
    with urllib.request.urlopen(f"{OLLAMA_URL}/api/tags", timeout=5) as resp:
        data = json.load(resp)
    return sorted(m["name"] for m in data.get("models", []))


def stream_chat(model, messages, think, stop_event):
    """Yield (kind, text) tuples; kind is 'thinking' or 'content'."""
    body = json.dumps({"model": model, "messages": messages,
                       "stream": True, "think": think}).encode()
    req = urllib.request.Request(f"{OLLAMA_URL}/api/chat", data=body,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=600) as resp:
        for line in resp:
            if stop_event.is_set():
                return
            if not line.strip():
                continue
            chunk = json.loads(line)
            if "error" in chunk:
                raise RuntimeError(chunk["error"])
            msg = chunk.get("message", {})
            if msg.get("thinking"):
                yield "thinking", msg["thinking"]
            if msg.get("content"):
                yield "content", msg["content"]
            if chunk.get("done"):
                yield "stats", chunk
                return


def gpu_share(model):
    """Return (size_bytes, percent_on_gpu) for a loaded model, or None."""
    try:
        with urllib.request.urlopen(f"{OLLAMA_URL}/api/ps", timeout=5) as resp:
            data = json.load(resp)
    except Exception:
        return None
    for m in data.get("models", []):
        if m.get("name") == model and m.get("size"):
            return m["size"], 100 * m.get("size_vram", 0) / m["size"]
    return None


def format_stats(stats, share):
    ns = 1e9
    parts = []
    ev, ed = stats.get("eval_count", 0), stats.get("eval_duration", 0)
    if ev and ed:
        parts.append(f"{ev / (ed / ns):.1f} tok/s")
        parts.append(f"{ev} tokens out")
    pc, pd = stats.get("prompt_eval_count", 0), stats.get("prompt_eval_duration", 0)
    if pc:
        rate = f" @ {pc / (pd / ns):.0f} tok/s" if pd else ""
        parts.append(f"{pc} tokens in{rate}")
    ld = stats.get("load_duration", 0) / ns
    if ld >= 0.5:
        parts.append(f"load {ld:.1f}s")
    parts.append(f"total {stats.get('total_duration', 0) / ns:.1f}s")
    if share:
        size, pct = share
        parts.append(f"{size / 2**30:.1f} GB, {pct:.0f}% GPU")
    return "  |  ".join(parts)


class ChatApp:
    def __init__(self, root):
        self.root = root
        self.messages = []
        self.events = queue.Queue()
        self.stop_event = threading.Event()
        self.busy = False
        self.last_stats = None

        root.title("Local LLM Chat")
        root.geometry("900x700")

        top = ttk.Frame(root, padding=6)
        top.pack(fill="x")
        ttk.Label(top, text="Model:").pack(side="left")
        self.model_var = tk.StringVar()
        self.model_box = ttk.Combobox(top, textvariable=self.model_var,
                                      state="readonly", width=30)
        self.model_box.pack(side="left", padx=4)
        ttk.Button(top, text="Refresh", command=self.load_models).pack(side="left")
        self.think_var = tk.BooleanVar(value=False)
        ttk.Checkbutton(top, text="Show thinking",
                        variable=self.think_var).pack(side="left", padx=10)
        ttk.Button(top, text="New chat", command=self.new_chat).pack(side="right")

        mid = ttk.Frame(root, padding=(6, 0))
        mid.pack(fill="both", expand=True)
        self.chat = tk.Text(mid, wrap="word", state="disabled",
                            font=("Segoe UI", 11), padx=8, pady=8)
        scroll = ttk.Scrollbar(mid, command=self.chat.yview)
        self.chat.configure(yscrollcommand=scroll.set)
        scroll.pack(side="right", fill="y")
        self.chat.pack(side="left", fill="both", expand=True)
        self.chat.tag_configure("user", foreground="#1a5fb4",
                                font=("Segoe UI", 11, "bold"))
        self.chat.tag_configure("assistant", foreground="#222222")
        self.chat.tag_configure("thinking", foreground="#888888",
                                font=("Segoe UI", 10, "italic"))
        self.chat.tag_configure("error", foreground="#c01c28")

        bottom = ttk.Frame(root, padding=6)
        bottom.pack(fill="x")
        self.entry = tk.Text(bottom, height=4, wrap="word", font=("Segoe UI", 11))
        self.entry.pack(side="left", fill="x", expand=True)
        self.entry.bind("<Return>", self.on_enter)
        btns = ttk.Frame(bottom)
        btns.pack(side="right", padx=(6, 0))
        self.send_btn = ttk.Button(btns, text="Send", command=self.send)
        self.send_btn.pack(fill="x")
        self.stop_btn = ttk.Button(btns, text="Stop", command=self.stop,
                                   state="disabled")
        self.stop_btn.pack(fill="x", pady=(4, 0))

        self.status = ttk.Label(root, text="", anchor="w", padding=(6, 0, 6, 4))
        self.status.pack(fill="x")

        self.load_models()
        self.entry.focus_set()
        self.root.after(50, self.poll_events)

    # --- helpers -----------------------------------------------------------
    def append(self, text, tag):
        self.chat.configure(state="normal")
        self.chat.insert("end", text, tag)
        self.chat.configure(state="disabled")
        self.chat.see("end")

    def set_busy(self, busy):
        self.busy = busy
        self.send_btn.configure(state="disabled" if busy else "normal")
        self.stop_btn.configure(state="normal" if busy else "disabled")

    def load_models(self):
        try:
            models = list_models()
        except Exception as exc:
            self.status.configure(text=f"Cannot reach Ollama at {OLLAMA_URL}: {exc}")
            return
        self.model_box["values"] = models
        if not models:
            self.status.configure(text="No models installed. Run: ollama pull gemma4:12b")
            return
        current = self.model_var.get()
        if current not in models:
            self.model_var.set(DEFAULT_MODEL if DEFAULT_MODEL in models else models[0])
        self.status.configure(text=f"{len(models)} model(s) available")

    # --- actions -----------------------------------------------------------
    def on_enter(self, event):
        if event.state & 0x1:  # Shift+Enter inserts a newline
            return None
        self.send()
        return "break"

    def new_chat(self):
        if self.busy:
            self.stop()
        self.messages = []
        self.chat.configure(state="normal")
        self.chat.delete("1.0", "end")
        self.chat.configure(state="disabled")

    def stop(self):
        self.stop_event.set()

    def send(self):
        if self.busy:
            return
        text = self.entry.get("1.0", "end").strip()
        model = self.model_var.get()
        if not text:
            return
        if not model:
            messagebox.showwarning("No model", "Select a model first.")
            return
        self.entry.delete("1.0", "end")
        self.messages.append({"role": "user", "content": text})
        self.append(f"You:\n{text}\n\n", "user")
        self.append(f"{model}:\n", "user")
        self.stop_event.clear()
        self.set_busy(True)
        self.status.configure(text="Generating...")
        self.last_stats = None
        threading.Thread(target=self.worker,
                         args=(model, list(self.messages), self.think_var.get()),
                         daemon=True).start()

    def worker(self, model, messages, think):
        reply = []
        try:
            for kind, piece in stream_chat(model, messages, think, self.stop_event):
                if kind == "stats":
                    self.events.put(("stats", format_stats(piece, gpu_share(model))))
                    continue
                if kind == "content":
                    reply.append(piece)
                self.events.put((kind, piece))
        except Exception as exc:
            self.events.put(("error", str(exc)))
        self.events.put(("done", "".join(reply)))

    def poll_events(self):
        try:
            while True:
                kind, payload = self.events.get_nowait()
                if kind == "thinking":
                    self.append(payload, "thinking")
                elif kind == "content":
                    self.append(payload, "assistant")
                elif kind == "stats":
                    self.last_stats = payload
                elif kind == "error":
                    self.append(f"\n[error] {payload}", "error")
                elif kind == "done":
                    if payload:
                        self.messages.append({"role": "assistant", "content": payload})
                    else:
                        self.messages.pop()  # drop unanswered user turn
                    self.append("\n\n", "assistant")
                    self.set_busy(False)
                    if self.stop_event.is_set():
                        self.status.configure(text="Stopped")
                    else:
                        self.status.configure(text=self.last_stats or "Ready")
        except queue.Empty:
            pass
        self.root.after(30, self.poll_events)


def main():
    root = tk.Tk()
    ChatApp(root)
    root.mainloop()


if __name__ == "__main__":
    main()
