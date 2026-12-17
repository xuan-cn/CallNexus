#!/usr/bin/env python3
"""Benchmark an OpenAI-compatible endpoint without calling CallNexus business actions."""

import argparse
import csv
import json
import math
import os
import re
import time
from concurrent.futures import ThreadPoolExecutor
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener

PROJECT_DEFAULT_MAX_TOKENS = 2048
GUIDED_MAX_TOKENS = 2048
MAX_REPLY_CHARS = 60

GUIDED = [
    ("outage", [], "我家停水了，阳光花园小区，帮我查一下原因。", "START_CAPABILITY", "outage_check"),
    ("bill", [], "帮我查一下户号00123456的欠费。", "START_CAPABILITY", "arrears"),
    ("bill_missing_account", [], "帮我查一下现在欠多少水费。", "START_CAPABILITY", "arrears"),
    ("confirm", ["您说的是要查询欠费信息吗？"], "对，就查刚才说的那一项。", "ACCEPT_CAPABILITY", None),
    ("repair", [], "厨房水管漏水了，请安排上门，地址是幸福苑一号楼。", "COLLECT", None),
    ("handoff", [], "这个问题我想跟值班人员说，能帮我转接一下吗？", "TRANSFER", None),
    ("faq", [], "请问可以通过什么渠道缴水费？", "CHAT", None),
]
CHAT = [
    ("greeting", [], "你好，请问怎么交水费？", None, None),
    ("address", [], "我不清楚片区，只知道小区叫阳光花园。", None, None),
    ("no_result", [], "还没查到停水原因吗？", None, None),
]
GUIDED_PROMPT = """你是供水热线对话办事助手。只返回一个 JSON 对象，不输出 Markdown、解释或分析。
用 action、reply、updates、ticketTitle、ticketSummary、ticketKind、capabilityId、
capabilityRequestQuote、capabilityFields、confirmationQuote 表达结果。只填动作所需字段。
reply 是电话口语，一到两句，最多 60 字；仅在需要时问一个问题。
明显无水并要求核查走 START_CAPABILITY，能力 outage_check，传入已知 location。
明确查欠费走 START_CAPABILITY，能力 arrears，传入已知 accountNo，保留前导零。
启动依据 capabilityRequestQuote 引用本轮原话中表达操作的连续片段，不要只引用地点或户号。
缺户号的欠费查询也启动能力，capabilityFields 填空对象，由子流程补问，不猜。已经在确认某能力时，
本轮明确同意用 ACCEPT_CAPABILITY，并在 confirmationQuote 引用用户整句。
上门报修走 COLLECT、ticketKind=formal，工单标题和摘要各一句，只写用户已提供的事实。
明确要求人工走 TRANSFER。缴费渠道等公开咨询走 CHAT、ticketKind=simple，只回答已有参考信息。
不得编造查询结果，不得声称已经建单或转接完成。"""
CHAT_PROMPT = """你是供水热线电话助手。只给用户一到两句自然的口语答复，最多 60 字。
不用标题、列表、Markdown 或分析；每轮最多问一个问题。没有实时结果时不要猜测。"""
CASE_CONTEXT = {
    "faq": "参考知识库：本测试可确认通过营业厅缴费，不提供其他渠道的信息。",
    "greeting": "参考知识库：本测试可确认通过营业厅缴费，不提供其他渠道的信息。",
    "address": "正在核查停水公告；只需记录用户提供的小区，暂未收到查询结果。",
    "no_result": "尚无核实的停水原因，且没有用户要求转人工。",
    "confirm": "上一轮待确认的能力是 arrears。仅在用户同意时接受，不重新启动其他能力。",
}
THINK_BLOCK = re.compile(r"<think>.*?</think>", re.S)
FIELDS = [
    "profile", "case", "status", "http_status", "total_ms", "ttft_ms", "prompt_tokens",
    "completion_tokens", "reasoning_tokens", "max_tokens", "finish_reason", "action", "reply_chars", "case_ok", "error",
]


def visible_content(content):
    content = THINK_BLOCK.sub("", content).lstrip()
    if content and ("<think>".startswith(content) or content.startswith("<think>")):
        return ""
    return content


def evaluate(case, content):
    case_name, _, question, expected_action, expected_capability = case
    if not expected_action:
        length = len(content.strip())
        return None, 0 < length <= MAX_REPLY_CHARS, length
    try:
        obj = json.loads(content)
    except ValueError:
        return None, False, None
    if not isinstance(obj, dict):
        return None, False, None
    action = obj.get("action")
    valid = action == expected_action and (not expected_capability or obj.get("capabilityId") == expected_capability)
    fields = obj.get("capabilityFields")
    reply = obj.get("reply")
    reply_length = len(reply.strip()) if isinstance(reply, str) else 0
    valid = valid and reply_length <= MAX_REPLY_CHARS
    if expected_action == "START_CAPABILITY":
        quote = obj.get("capabilityRequestQuote")
        valid = valid and isinstance(quote, str) and bool(quote.strip()) and quote.strip() in question
        valid = valid and (not isinstance(fields, dict) or quote not in fields.values())
    if case_name == "bill":
        valid = valid and isinstance(fields, dict) and fields.get("accountNo") == "00123456"
    elif case_name == "bill_missing_account":
        valid = valid and fields in (None, {})
    elif case_name == "outage":
        valid = valid and isinstance(fields, dict) and fields.get("location") == "阳光花园小区"
    elif case_name == "confirm":
        valid = valid and obj.get("confirmationQuote") == question
    elif case_name == "repair":
        valid = valid and obj.get("ticketKind") == "formal"
    elif case_name == "faq":
        valid = valid and obj.get("ticketKind") == "simple" and isinstance(reply, str) and "营业厅" in reply
    return action, valid, reply_length


def run(args, profile, case):
    name, history, question, _, _ = case
    streaming = profile == "chat"
    prompt = CHAT_PROMPT if streaming else GUIDED_PROMPT
    if name in CASE_CONTEXT:
        prompt += "\n本轮上下文：" + CASE_CONTEXT[name]
    messages = [{"role": "system", "content": prompt}]
    if history:
        messages.append({"role": "user", "content": "帮我查一下费用。"})
        messages.extend({"role": "assistant", "content": value} for value in history)
    messages.append({"role": "user", "content": question})
    max_tokens = args.max_tokens if streaming else min(args.max_tokens, GUIDED_MAX_TOKENS)
    payload = dict(model=args.model, messages=messages, max_tokens=max_tokens,
                   temperature=args.temperature, stream=streaming)
    if streaming and not args.no_stream_usage:
        payload["stream_options"] = {"include_usage": True}
    if args.disable_thinking:
        payload["chat_template_kwargs"] = {"enable_thinking": False}
    headers = {"Content-Type": "application/json"}
    if os.getenv("LLM_API_KEY"):
        headers["Authorization"] = "Bearer " + os.environ["LLM_API_KEY"]
    request = Request(args.base_url.rstrip("/") + "/chat/completions",
                      data=json.dumps(payload, ensure_ascii=False).encode("utf-8"), headers=headers)
    opener = build_opener(ProxyHandler({}))
    row = dict(profile=profile, case=name, status="error", case_ok=False, max_tokens=max_tokens)
    usage, content, finish = {}, "", None
    start = time.perf_counter()
    try:
        with opener.open(request, timeout=args.timeout) as response:
            row["http_status"] = response.status
            if streaming:
                done = False
                for raw in response:
                    line = raw.decode("utf-8").strip()
                    if not line.startswith("data:"):
                        continue
                    data = line[5:].strip()
                    if data == "[DONE]":
                        done = True
                        break
                    item = json.loads(data)
                    if "error" in item:
                        raise ValueError("SSE model error")
                    usage = item.get("usage") or usage
                    for choice in item.get("choices") or []:
                        finish = choice.get("finish_reason") or finish
                        content += (choice.get("delta") or {}).get("content") or ""
                        if "ttft_ms" not in row and visible_content(content):
                            row["ttft_ms"] = elapsed_ms(start)
                if not done and finish is None:
                    raise ValueError("incomplete SSE response")
            else:
                item = json.load(response)
                usage = item.get("usage") or {}
                choice = item["choices"][0]
                content = choice["message"].get("content") or ""
                finish = choice.get("finish_reason")
        row["status"] = "ok"
        row["action"], row["case_ok"], row["reply_chars"] = evaluate(case, visible_content(content))
        if finish == "length":
            row["case_ok"] = False
    except HTTPError as exc:
        row.update(http_status=exc.code, error="HTTPError")
    except (OSError, ValueError, KeyError, IndexError) as exc:
        row["error"] = type(exc).__name__
    row.update(total_ms=elapsed_ms(start), finish_reason=finish, prompt_tokens=usage.get("prompt_tokens"),
               completion_tokens=usage.get("completion_tokens"),
               reasoning_tokens=(usage.get("completion_tokens_details") or {}).get("reasoning_tokens"))
    return row


def elapsed_ms(start):
    return round((time.perf_counter() - start) * 1000, 2)


def percentiles(values):
    values = sorted(values)
    return {f"p{p}": values[math.ceil(len(values) * p / 100) - 1] if values else None for p in (50, 95, 99)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="OpenAI API base, including /v1")
    parser.add_argument("--model", required=True, help="Exact served model ID from GET /v1/models")
    parser.add_argument("--profile", choices=("guided", "chat", "both"), default="both")
    parser.add_argument("--requests", type=int, default=20, help="Measured requests per profile")
    parser.add_argument("--concurrency", type=int, default=1)
    parser.add_argument("--warmup", type=int, default=3)
    parser.add_argument("--timeout", type=float, default=30)
    parser.add_argument("--max-tokens", type=int, default=PROJECT_DEFAULT_MAX_TOKENS,
                        help="Assistant output budget; guided profile caps at 2048")
    parser.add_argument("--temperature", type=float, default=0.2)
    parser.add_argument("--disable-thinking", action="store_true", help="vLLM/Qwen chat-template extension")
    parser.add_argument("--no-stream-usage", action="store_true", help="For servers without stream_options support")
    parser.add_argument("--output", default="qwen3-benchmark.csv")
    args = parser.parse_args()
    if min(args.requests, args.concurrency, args.max_tokens) < 1 or args.warmup < 0 or args.timeout <= 0:
        parser.error("requests, concurrency, max-tokens and timeout must be positive; warmup can be zero")
    profiles = ("guided", "chat") if args.profile == "both" else (args.profile,)
    with open(args.output, "w", newline="", encoding="utf-8-sig") as out:
        writer = csv.DictWriter(out, fieldnames=FIELDS)
        writer.writeheader()
        for profile in profiles:
            cases = GUIDED if profile == "guided" else CHAT
            for index in range(args.warmup):
                row = run(args, profile, cases[index % len(cases)])
                if row["status"] != "ok":
                    parser.exit(1, f"Warmup failed: {profile} HTTP={row.get('http_status')} {row.get('error')}.\n")
            with ThreadPoolExecutor(max_workers=args.concurrency) as pool:
                start = time.perf_counter()
                rows = list(pool.map(lambda i: run(args, profile, cases[i % len(cases)]), range(args.requests)))
                wall_s = time.perf_counter() - start
            writer.writerows(rows)
            out.flush()
            successful = [row for row in rows if row["status"] == "ok"]
            print(json.dumps(dict(profile=profile, requests=len(rows), concurrency=args.concurrency,
                                  api_ok=len(successful), case_ok=sum(bool(row["case_ok"]) for row in rows),
                                  requests_per_second=round(len(rows) / wall_s, 2),
                                  total_ms=percentiles([row["total_ms"] for row in successful]),
                                  ttft_ms=percentiles([row["ttft_ms"] for row in successful if "ttft_ms" in row]))))


if __name__ == "__main__":
    main()
