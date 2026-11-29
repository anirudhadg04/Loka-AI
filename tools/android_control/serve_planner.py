"""OpenAI-compatible FastAPI server for the fine-tuned LOKA AndroidControl planner."""

from __future__ import annotations

import os
from typing import Any, Dict, List

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel

app = FastAPI(title="LOKA AndroidControl UI Planner")

_MODEL_PATH = os.environ.get("LOKA_PLANNER_MODEL", "out/loka-android-control-lora")
_TOKENIZER = None
_MODEL = None


class ChatMessage(BaseModel):
    role: str
    content: str


class ChatRequest(BaseModel):
    model: str = "loka-android-control-planner"
    messages: List[ChatMessage]
    temperature: float = 0.0
    max_tokens: int = 550


def _load_model() -> tuple[Any, Any]:
    global _TOKENIZER, _MODEL
    if _TOKENIZER is None or _MODEL is None:
        from transformers import AutoModelForCausalLM, AutoTokenizer  # type: ignore

        _TOKENIZER = AutoTokenizer.from_pretrained(_MODEL_PATH, use_fast=True)
        _MODEL = AutoModelForCausalLM.from_pretrained(_MODEL_PATH, device_map="auto")
    return _TOKENIZER, _MODEL


@app.post("/v1/chat/completions")
def chat_completions(req: ChatRequest) -> Dict[str, Any]:
    if not req.messages:
        raise HTTPException(status_code=400, detail="messages must not be empty")
    tokenizer, model = _load_model()
    prompt = tokenizer.apply_chat_template(
        [{"role": m.role, "content": m.content} for m in req.messages],
        tokenize=False,
        add_generation_prompt=True,
    )
    inputs = tokenizer(prompt, return_tensors="pt").to(model.device)
    outputs = model.generate(
        **inputs,
        max_new_tokens=min(req.max_tokens, 550),
        do_sample=req.temperature > 0.0,
        temperature=max(req.temperature, 1e-5) if req.temperature > 0.0 else None,
    )
    generated = outputs[0][inputs["input_ids"].shape[1]:]
    content = tokenizer.decode(generated, skip_special_tokens=True).strip()
    return {
        "model": req.model,
        "choices": [{"index": 0, "message": {"role": "assistant", "content": content}}],
    }
