# Local LLM Chat GUI

A small desktop chat window for a local [Ollama](https://ollama.com) server. It uses tkinter from Python's standard library, so there's nothing extra to install.

## Quick start

```bash
# Ollama must be running (the tray app starts it on login)
ollama pull gemma4:12b   # default model
cd localllm
python chat_gui.py
```

## Features

- Pick any installed model from the dropdown (use **Refresh** after `ollama pull`)
- Replies appear as they're generated, and **Stop** cancels one partway
- **Show thinking** displays the model's reasoning for models that support it
- Enter sends, Shift+Enter adds a new line, **New chat** clears the history

## Configuration

`OLLAMA_URL` and `DEFAULT_MODEL` are set at the top of `chat_gui.py`.
