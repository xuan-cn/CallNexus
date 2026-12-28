"""Replay exported synthetic requests. No workflow calls, retries or ticket writes."""
import argparse
import csv
import json
import math
import os
import statistics
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

MODES = ("legacy", "lite", "optimized")
COLUMNS = ("concurrency", "round", "case", "protocol", "ms", "input", "output", "cached",
           "action", "action_ok", "case_ok", "retries", "error")


def expected(case):
    if case in (1, 2, 11, 12):
        return ("START_CAPABILITY",)
    if case in (4, 5, 9, 13, 15, 16):
        return ("COLLECT", "CONFIRM_FIELDS")
    return ({3: "TRANSFER", 14: "ACCEPT_CAPABILITY", 17: "CANCEL", 18: "END_CALL"}.get(case, "CHAT"),)


def check(case, d, mode, speech):
    if d["action"] not in expected(case):
        return False
    if d["action"] == "CHAT":
        return bool(d.get("reply", "").strip() and d.get("ticketKind") == "simple" and
                    (mode == "optimized" or (d.get("ticketTitle") and d.get("ticketSummary"))))
    if case in (1, 2, 11, 12):
        quote = (d.get("capabilityRequestQuote") or "").strip()
        fields = d.get("capabilityFields") or {}
        name = {1: "余额", 2: "欠费"}.get(case, "付款记录")
        return (d.get("capabilityId") == "lookup_" + name and bool(quote) and quote in speech
                and not quote.isdigit() and fields == ({"accountNo": "00123456"} if case == 2 else {}))
    if case in (14, 18):
        return d.get("confirmationQuote") == speech
    if case in (3, 17):
        return True
    topic = {4: "报修", 13: "反馈", 15: "报修"}.get(case, "投诉")
    return (d.get("ticketKind") == "formal" and topic in (d.get("businessPath") or "")
            and bool(d.get("ticketSummary")) and (case != 15 or (d.get("updates") or {}).get("place") == "乙路"))


def run(job, args):
    concurrency, iteration, case, mode, messages = job
    body = dict(messages=messages, model=args.model, temperature=args.temperature, max_tokens=args.max_tokens,
                stream=False, response_format={"type": "json_object"}, chat_template_kwargs={"enable_thinking": False})
    headers = {"Content-Type": "application/json"}
    if os.getenv("MODEL_API_KEY"):
        headers["Authorization"] = "Bearer " + os.environ["MODEL_API_KEY"]
    request = urllib.request.Request(args.url, data=json.dumps(body, ensure_ascii=False).encode(), headers=headers)
    usage, action, selected, ok, error = {}, "", False, False, ""
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(request, timeout=args.timeout) as response:
            result = json.load(response)
        usage = result.get("usage") or {}
        choice = result["choices"][0]
        if choice.get("finish_reason") == "length":
            error = "length"
        else:
            decision = json.loads(choice["message"]["content"])
            action = decision["action"]
            selected = action in expected(case)
            ok = check(case, decision, mode, messages[-1]["content"])
    except Exception as exc:
        error = type(exc).__name__
    ms = round((time.perf_counter() - start) * 1000, 2)
    return dict(zip(COLUMNS, (concurrency, iteration, case, mode, ms, usage.get("prompt_tokens"),
                usage.get("completion_tokens"), (usage.get("prompt_tokens_details") or {}).get("cached_tokens"),
                action if action in expected(case) else "OTHER", selected, ok, 0, error)))


def summarize(rows):
    times = sorted(r["ms"] for r in rows if not r["error"])
    summary = {"n": len(rows), "mean_ms": round(statistics.mean(times), 2) if times else "NA"}
    for p in (50, 95, 99):
        summary["p%d_ms" % p] = times[math.ceil(len(times) * p / 100) - 1] if times else "NA"
    for field in ("input", "output", "cached"):
        values = [r[field] for r in rows if r[field] is not None]
        summary[field + "_mean"] = round(statistics.mean(values), 2) if values else "NA"
        summary[field + "_reported"] = len(values)
    for field in ("action_ok", "case_ok", "error", "retries"):
        summary[field + "_pct"] = round(100 * sum(bool(r[field]) for r in rows) / len(rows), 2)
    return summary


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("pairs")
    parser.add_argument("--url", required=True, help="Full test chat completions URL")
    parser.add_argument("--model", required=True)
    parser.add_argument("--system-prompt", help="UTF-8 role prompt shared across protocols")
    parser.add_argument("--rounds", type=int, default=1)
    parser.add_argument("--concurrency", default="1")
    parser.add_argument("--temperature", type=float, default=0)
    parser.add_argument("--max-tokens", type=int, default=2048)
    parser.add_argument("--timeout", type=float, default=60)
    parser.add_argument("--out", default="guided-ab.csv")
    args = parser.parse_args()
    levels = [int(s) for s in args.concurrency.split(",")]
    if args.rounds < 1 or not all(1 <= n <= 30 for n in levels):
        parser.error("rounds >= 1, concurrency 1..30")
    with open(args.pairs, encoding="utf-8") as source:
        pairs = json.load(source)
    modes = [m for m in MODES if all(m in pair for pair in pairs)]
    if not pairs or modes[:2] != ["legacy", "lite"]:
        parser.error("Invalid paired fixture")
    if args.system_prompt:
        with open(args.system_prompt, encoding="utf-8-sig") as source:
            role = source.read()
        for pair in pairs:
            for mode in modes:
                pair[mode][0]["content"] = role
    with open(args.out, "w", encoding="utf-8-sig", newline="") as file:
        writer = csv.DictWriter(file, fieldnames=COLUMNS)
        writer.writeheader()
        for level in levels:
            groups = {mode: [] for mode in modes}
            with ThreadPoolExecutor(max_workers=level) as pool:
                for n in range(args.rounds):
                    # Keep each concurrent batch on a single protocol. Rotate order between rounds.
                    for i in range(len(modes)):
                        mode = modes[(i + n) % len(modes)]
                        jobs = [(level, n, j % len(pairs), mode, pairs[j % len(pairs)][mode])
                                for j in range(math.ceil(level / len(pairs)) * len(pairs))]
                        for row in pool.map(lambda job: run(job, args), jobs):
                            groups[mode].append(row)
                            writer.writerow(row)
                        file.flush()
            for mode, rows in groups.items():
                print(level, mode, json.dumps(summarize(rows)), flush=True)


if __name__ == "__main__":
    main()
