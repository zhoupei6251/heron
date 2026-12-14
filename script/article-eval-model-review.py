#!/usr/bin/env python3
"""图文评测（P0）附加列：模型代评。只是对照，不替代人工盲评，结论以 review*.csv 为准。

用法：python script/article-eval-model-review.py <跑批目录> [--env D:/zhoupei/heron/.env]

读取 <跑批目录>/blind/*.md 与 review.csv 里的参照链接，按 README 同一口径打三项分，
写到 <跑批目录>/model-review.csv（文件名不以 review 开头，人工统计不会误读）。
- 点开意愿：只给模型看标题和首段，与人工口径一致；
- 读完意愿、信息增量：给全文；新闻题的参照是原报道，抓正文纯文本一并给出。
两个读者角色各评一遍（reviewer = model-<角色>）。模型配置读 .env：
HERON_REAL_MODEL_BASE / HERON_REAL_MODEL_KEY，模型名优先 HERON_REVIEW_MODEL，其次 HERON_REAL_MODEL。
任何一篇解析失败直接报错退出，不写半份结果。只用标准库。
"""
import csv
import html
import json
import re
import sys
import time
import urllib.request
from pathlib import Path

PERSONAS = {
    "commuter": "你是今日头条的普通读者，通勤路上刷信息流，耐心有限，对套话、注水、重复很敏感。",
    "informed": "你是对这个领域有些了解的读者，已经看过不少同题报道，只为新信息和讲透的道理停留。",
}
RUBRIC = "锚点：5 = 比参照明显好；4 = 略好；3 = 相当；2 = 略差；1 = 明显差，或有事实、表达硬伤。"
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36"


def dotenv(path):
    values = {}
    for line in Path(path).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            k, v = line.split("=", 1)
            values[k.strip()] = v.strip().strip('"').strip("'")
    return values


def chat(cfg, system, user, retries=3):
    body = json.dumps({"model": cfg["model"], "temperature": 0.2,
                       "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}]}).encode()
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(cfg["base"].rstrip("/") + "/chat/completions", data=body, method="POST",
                                         headers={"Content-Type": "application/json",
                                                  "Authorization": "Bearer " + cfg["key"]})
            with urllib.request.urlopen(req, timeout=180) as resp:
                text = json.loads(resp.read().decode("utf-8"))["choices"][0]["message"]["content"]
            match = re.search(r"\{.*\}", text, re.S)
            if not match:
                raise ValueError("模型没有返回 JSON: " + text[:200])
            return json.loads(match.group(0))
        except Exception as e:  # 网络或格式抖动重试三次；仍失败就整体退出
            last = e
            time.sleep(3 * (attempt + 1))
    raise RuntimeError(f"模型代评失败: {last}")


def score(node, key):
    value = int(node[key])
    if not 1 <= value <= 5:
        raise ValueError(f"{key} 超出 1-5: {value}")
    return value


def title_and_lead(markdown):
    title, lead = "", ""
    for line in markdown.splitlines():
        line = line.strip()
        if not line or line.startswith("![") or line.startswith(">"):
            continue
        if line.startswith("#") and not title:
            title = line.lstrip("#").strip()
            continue
        if title and not line.startswith("#"):
            lead = line
            break
    return title, lead


def reference_text(url, limit=6000):
    if not url:
        return ""
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=30) as resp:
        raw = resp.read().decode("utf-8", "replace")
    raw = re.sub(r"(?is)<(script|style|noscript)[^>]*>.*?</\1>", " ", raw)
    text = html.unescape(re.sub(r"(?s)<[^>]+>", " ", raw))
    return re.sub(r"\s+", " ", text).strip()[:limit]


def main(argv):
    if not argv:
        print(__doc__)
        return 2
    run = Path(argv[0])
    env_path = argv[argv.index("--env") + 1] if "--env" in argv else "D:/zhoupei/heron/.env"
    env = dotenv(env_path)
    cfg = {"base": env["HERON_REAL_MODEL_BASE"], "key": env["HERON_REAL_MODEL_KEY"],
           "model": env.get("HERON_REVIEW_MODEL") or env["HERON_REAL_MODEL"]}
    with open(run / "review.csv", encoding="utf-8-sig", newline="") as f:
        sheet = list(csv.DictReader(f))

    refs = {}
    rows = []
    for item in sheet:
        token, ref = item["token"], (item.get("reference") or "").strip()
        article = (run / "blind" / f"{token}.md").read_text(encoding="utf-8")
        if ref and ref not in refs:
            refs[ref] = reference_text(ref)
        title, lead = title_and_lead(article)
        for code, persona in PERSONAS.items():
            click = chat(cfg, persona,
                         "你在信息流里只看到下面的标题和首段。会不会点开？只按这两样打分，1-5。\n" + RUBRIC
                         + "\n参照：同一信息流里同题内容的一般水平。\n\n标题：" + title + "\n首段：" + lead
                         + '\n\n只输出 JSON：{"click_intent": 1-5, "why": "一句话"}')
            ref_part = ("参照（原报道正文，截取）：\n" + refs[ref]) if ref else "没有参照稿，和你印象里的同题内容比。"
            body = chat(cfg, persona,
                        "读下面这篇文章，回答两项，各 1-5：read_through 会不会读完；info_gain 读完是否比参照多知道了东西或多讲清楚了。\n"
                        + RUBRIC + "\n如果在某段想离开，写出段落开头几个字。\n\n" + ref_part + "\n\n文章：\n" + article
                        + '\n\n只输出 JSON：{"read_through": 1-5, "info_gain": 1-5, "leave_at": "段落开头或空", "why": "一句话"}')
            note = f"点开:{click.get('why', '')}｜读完:{body.get('why', '')}｜离开:{body.get('leave_at', '')}"
            rows.append([token, ref, f"model-{code}", score(click, "click_intent"), score(body, "read_through"),
                         score(body, "info_gain"), note.replace("\n", " ")])
            print(f"{token} model-{code}: {rows[-1][3]} {rows[-1][4]} {rows[-1][5]}", flush=True)

    with open(run / "model-review.csv", "w", encoding="utf-8", newline="") as f:
        writer = csv.writer(f, lineterminator="\n")
        writer.writerow(["token", "reference", "reviewer", "click_intent", "read_through", "info_gain", "notes"])
        writer.writerows(rows)
    print(f"model={cfg['model']} 写入 {run / 'model-review.csv'}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
