"""Cross-endpoint cache probe using synthetic conversations."""
import argparse
import json
import re
import time
import urllib.error
import urllib.request
import uuid


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", required=True, help="Origin, without /v1")
    parser.add_argument("--model", default="qwen3.6-35b-a3b")
    parser.add_argument("--block", type=int, default=1056)
    args = parser.parse_args()
    base = args.base.rstrip("/")
    client = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def post(path, **data):
        req = urllib.request.Request(base + path, json.dumps(dict(model=args.model, **data)).encode(),
                                     {"Content-Type": "application/json"})
        try:
            with client.open(req, timeout=30) as response:
                return json.load(response)
        except urllib.error.HTTPError as exc:
            raw = exc.read(8192).decode("utf-8", "replace")
            try:
                obj = json.loads(raw)
                error = obj.get("error", obj) if isinstance(obj, dict) else obj
                detail = error.get("message") or error.get("detail") or error if isinstance(error, dict) else error
            except ValueError:
                detail = raw
            raise SystemExit(f"{path} HTTP {exc.code}: {str(detail)[:500]}") from None

    def counters():
        totals = {}
        with client.open(base + "/metrics", timeout=5) as response:
            for line in response:
                m = re.match(r'^vllm:prefix_cache_(queries|hits)_total\{([^}]*)\}\s+(\S+)', line.decode())
                if m and 'model_name="' + args.model + '"' in m[2]:
                    totals[m[1]] = totals.get(m[1], 0) + int(float(m[3]))
        return totals["queries"], totals["hits"]

    fixed = [dict(role="system", content=uuid.uuid4().hex + " 你是供水热线助手。"),
             dict(role="system", content="\n".join("测试资料%d：仅依据已确认的资料回答，不能编造。" % i
                                                  for i in range(240)))]
    kwargs = dict(chat_template_kwargs={"enable_thinking": False})
    if args.block < 16:
        parser.error("block must be at least 16")
    def tokenize(suffix):
        return post("/tokenize", messages=fixed + suffix, add_generation_prompt=True, **kwargs)["tokens"]

    tokens = tokenize([dict(role="user", content="A")])
    other = tokenize([dict(role="system", content="B"), dict(role="user", content="C")])
    common = next((i for i, (a, b) in enumerate(zip(tokens, other)) if a != b),
                  min(len(tokens), len(other)))
    if common == len(tokens) == len(other):
        raise SystemExit("Tokenization ignored different messages; prefill skipped")
    boundary = (common - 1) // args.block * args.block
    if boundary <= 0:
        raise SystemExit("Fixed prompt too short")
    print("commonTokens", common, "boundary", boundary)

    def measure(label, path, **data):
        q, h = counters()
        start = time.monotonic()
        usage = post(path, temperature=0, stream=False, **data)["usage"]
        elapsed = round((time.monotonic() - start) * 1000)
        time.sleep(1)
        q2, h2 = counters()
        valid = q2 - q == usage["prompt_tokens"] and 0 <= h2 - h <= q2 - q
        print(label, "ms", elapsed, "input", usage["prompt_tokens"], "output", usage["completion_tokens"],
              "queries", q2 - q, "hits", h2 - h, "OK" if valid else "CHECK_COUNTERS", flush=True)

    for i in range(4):
        if i == 2:
            measure("prime", "/v1/completions", prompt=tokens[:boundary + 1], max_tokens=1,
                    add_special_tokens=False)
        messages = fixed + [dict(role="system", content="本轮测试序号：%d" % i),
                            dict(role="user", content="请只回复您好。")]
        measure("chat-%d" % (i + 1), "/v1/chat/completions", messages=messages, max_tokens=8, **kwargs)


if __name__ == "__main__":
    main()
