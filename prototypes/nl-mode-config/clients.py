"""Thin HTTP clients: Jev through OpenRouter's Decisions API, and two LLMs for
structured extraction with the same extract() interface: Gemini, and DeepSeek
V3.2 through OpenRouter's chat API. Plain requests, no vendor SDKs, so any of
them is easy to swap (Bedrock DeepSeek is next, once the account's quota allows).
"""

from __future__ import annotations

import json
import os
import time

import requests

TIMEOUT = 20


class ModelError(RuntimeError):
    """A model call failed; the message is safe to show the user."""


class Jev:
    url = "https://openrouter.ai/api/v1/decisions"

    def __init__(self, api_key: str | None = None, model: str | None = None):
        self.api_key = api_key or os.environ.get("OPENROUTER_API_KEY", "")
        self.model = model or os.environ.get("JEV_MODEL", "typesafe/jev-1.14")

    def decide(self, state: str, questions: dict) -> tuple[dict, dict]:
        """Returns (answers, meta). questions: {id: {type, instructions, criteria}}."""
        if not self.api_key:
            raise ModelError("OPENROUTER_API_KEY is not set (see .env.example).")
        body = {"model": self.model, "state": state, "questions": questions}
        t = time.perf_counter()
        r = requests.post(self.url, json=body, timeout=TIMEOUT,
                          headers={"Authorization": f"Bearer {self.api_key}", "X-Title": "nl-mode-config prototype"})
        ms = round((time.perf_counter() - t) * 1000)
        if r.status_code != 200:
            raise ModelError(_http_reason("Jev", r))
        data = r.json()
        return data.get("answers", {}), {"ms": ms, "model": data.get("model"), "usage": data.get("usage")}


class Gemini:
    def __init__(self, api_key: str | None = None, model: str | None = None):
        self.api_key = api_key or os.environ.get("GEMINI_API_KEY", "")
        self.model = model or os.environ.get("GEMINI_MODEL", "gemini-3.5-flash-lite")
        # Free-tier quotas are per model, so a fallback also helps with 429s.
        fallbacks = os.environ.get("GEMINI_FALLBACK_MODELS", "gemini-3.5-flash,gemini-flash-lite-latest")
        self.models = [self.model] + [m.strip() for m in fallbacks.split(",") if m.strip() and m.strip() != self.model]

    MAX_WAIT_SEC = 8   # longest server-suggested retry delay we wait out in-request

    def extract(self, system: str, prompt: str, schema: dict) -> tuple[dict, dict]:
        if not self.api_key:
            raise ModelError("GEMINI_API_KEY is not set (see .env.example).")
        body = {
            "systemInstruction": {"parts": [{"text": system}]},
            "contents": [{"role": "user", "parts": [{"text": prompt}]}],
            "generationConfig": {"temperature": 0, "responseMimeType": "application/json", "responseSchema": schema},
        }
        t = time.perf_counter()
        attempts, last = [], None
        for model in self.models:
            for retry in range(2):
                url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
                try:
                    r = requests.post(url, json=body, timeout=TIMEOUT, headers={"x-goog-api-key": self.api_key})
                except requests.RequestException as e:
                    attempts.append(f"{model}: {type(e).__name__}")
                    last = ModelError(f"Gemini unreachable ({type(e).__name__}).")
                    break
                if r.status_code == 200:
                    out = _gemini_json(r.json())
                    ms = round((time.perf_counter() - t) * 1000)
                    return out, {"ms": ms, "model": model, "usage": r.json().get("usageMetadata"),
                                 "attempts": attempts or None}
                attempts.append(f"{model}: {r.status_code}")
                last = ModelError(_http_reason("Gemini", r))
                if r.status_code == 429 and retry == 0:
                    wait = _retry_after(r)
                    if wait is not None and wait <= self.MAX_WAIT_SEC:
                        time.sleep(wait + 0.5)
                        continue
                if r.status_code in (500, 503, 504) and retry == 0:
                    time.sleep(1.5)  # brief overload: one quick retry before moving on
                    continue
                if r.status_code in (429, 500, 503, 504):
                    break          # try the next model
                raise last         # 4xx we can't fix by retrying
        raise last or ModelError("Gemini call failed.")


class OpenRouterLLM:
    """DeepSeek V3.2 (or another chat model) through OpenRouter with a strict JSON schema.
    Every request asks for providers that don't collect prompts and that support the schema."""
    url = "https://openrouter.ai/api/v1/chat/completions"

    def __init__(self, api_key: str | None = None, model: str | None = None):
        self.api_key = api_key or os.environ.get("OPENROUTER_API_KEY", "")
        self.model = model or os.environ.get("DEEPSEEK_MODEL", "deepseek/deepseek-v3.2")
        self.models = [self.model]

    def extract(self, system: str, prompt: str, schema: dict) -> tuple[dict, dict]:
        if not self.api_key:
            raise ModelError("OPENROUTER_API_KEY is not set (see .env.example).")
        body = {
            "model": self.model, "temperature": 0, "max_tokens": 500,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": prompt}],
            "response_format": {"type": "json_schema",
                                "json_schema": {"name": "fields", "strict": True, "schema": json_schema(schema)}},
            "provider": {"data_collection": "deny", "require_parameters": True, "sort": "latency"},
        }
        t = time.perf_counter()
        attempts, last = [], None
        for retry in range(3):
            try:
                r = requests.post(self.url, json=body, timeout=TIMEOUT,
                                  headers={"Authorization": f"Bearer {self.api_key}",
                                           "X-Title": "nl-mode-config prototype"})
            except requests.RequestException as e:
                attempts.append(f"{type(e).__name__}")
                last = ModelError(f"DeepSeek unreachable ({type(e).__name__}).")
                continue
            if r.status_code == 200:
                data = r.json()
                try:
                    out = json.loads(data["choices"][0]["message"]["content"])
                except (KeyError, IndexError, TypeError, json.JSONDecodeError) as e:
                    raise ModelError(f"DeepSeek returned no usable JSON ({type(e).__name__}).") from e
                return out, {"ms": round((time.perf_counter() - t) * 1000), "model": data.get("model", self.model),
                             "usage": data.get("usage"), "provider": data.get("provider"),
                             "attempts": attempts or None}
            attempts.append(str(r.status_code))
            last = ModelError(_http_reason("DeepSeek", r))
            if r.status_code not in (429, 500, 502, 503, 504):
                raise last
            time.sleep(min(_retry_after(r) or 1.5 * (retry + 1), 8))
        raise last or ModelError("DeepSeek call failed.")


def json_schema(s: dict) -> dict:
    """The Gemini-style schema (uppercase types, `nullable`) as strict JSON Schema:
    every property required, nulls allowed where the field can be left out, no extra keys."""
    t = s["type"].lower()
    if t == "object":
        props = {k: json_schema(v) for k, v in s.get("properties", {}).items()}
        out: dict = {"type": "object", "properties": props, "required": list(props), "additionalProperties": False}
    elif t == "array":
        out = {"type": "array", "items": json_schema(s["items"])}
    else:
        out = {"type": t}
    if s.get("enum"):
        out["enum"] = list(s["enum"]) + ([None] if s.get("nullable") else [])
    if s.get("nullable"):
        out["type"] = [out["type"], "null"]
    if s.get("description"):
        out["description"] = s["description"]
    return out


LLMS = {"gemini": Gemini, "deepseek": OpenRouterLLM}


def _gemini_json(data: dict) -> dict:
    try:
        return json.loads(data["candidates"][0]["content"]["parts"][0]["text"])
    except (KeyError, IndexError, json.JSONDecodeError) as e:
        raise ModelError(f"Gemini returned no usable JSON ({type(e).__name__}).") from e


def _retry_after(r: requests.Response) -> float | None:
    """Seconds the server asks us to wait: RetryInfo.retryDelay ("5.2s") or a Retry-After header."""
    try:
        for d in r.json().get("error", {}).get("details", []):
            if str(d.get("@type", "")).endswith("RetryInfo") and d.get("retryDelay", "").endswith("s"):
                return float(d["retryDelay"][:-1])
    except (ValueError, AttributeError):
        pass
    try:
        return float(r.headers.get("Retry-After", ""))
    except ValueError:
        return None


def _http_reason(name: str, r: requests.Response) -> str:
    hints = {401: "bad API key", 402: "out of credit", 403: "blocked or spend limit", 429: "rate limited, try again shortly"}
    try:
        detail = r.json().get("error", {})
        detail = detail.get("message") if isinstance(detail, dict) else str(detail)
    except ValueError:
        detail = r.text[:200]
    return f"{name} call failed ({r.status_code}{', ' + hints[r.status_code] if r.status_code in hints else ''}): {detail}"
