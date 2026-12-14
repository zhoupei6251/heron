#!/usr/bin/env python3
"""图文评测（P0）：合并人工盲评与机器分，输出相关性。

用法：python script/article-eval-score.py <跑批目录> [--panel human|model]

跑批目录由 ArticleEvalBatchTest 生成，需含 scores.csv、blind-map.csv，以及评审填好的
review.csv（可多份：review.csv、review-*.csv 都会读取）。结果打印到标准输出，并写入
<跑批目录>/summary.md。

--panel model 读 model-review*.csv（article-eval-model-review.py 的产物），写 summary-model.md，
标题注明「模型代评」：它是附加列，不作结论，两种评审不混算。只用标准库。
"""
import csv
import math
import sys
from pathlib import Path

HUMAN = ["click_intent", "read_through", "info_gain"]
MACHINE = ["deterministic", "editorial", "combined"]


def read_csv(path):
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def parse_score(raw, where):
    value = int(raw)
    if not 1 <= value <= 5:
        raise ValueError(f"{where}: 分数必须在 1-5 之间，实际 {raw}")
    return value


def pearson(xs, ys):
    n = len(xs)
    if n < 3:
        return None
    mx, my = sum(xs) / n, sum(ys) / n
    sxx = sum((x - mx) ** 2 for x in xs)
    syy = sum((y - my) ** 2 for y in ys)
    if sxx == 0 or syy == 0:
        return None
    sxy = sum((x - mx) * (y - my) for x, y in zip(xs, ys))
    return sxy / math.sqrt(sxx * syy)


def ranks(values):
    order = sorted(range(len(values)), key=lambda i: values[i])
    result = [0.0] * len(values)
    i = 0
    while i < len(order):
        j = i
        while j + 1 < len(order) and values[order[j + 1]] == values[order[i]]:
            j += 1
        rank = (i + j) / 2 + 1
        for k in range(i, j + 1):
            result[order[k]] = rank
        i = j + 1
    return result


def spearman(xs, ys):
    return pearson(ranks(xs), ranks(ys))


def fmt(value):
    return "n/a" if value is None else f"{value:+.2f}"


def mean(values):
    return sum(values) / len(values) if values else None


def main():
    args = sys.argv[1:]
    panel = "human"
    if "--panel" in args:
        i = args.index("--panel")
        panel = args[i + 1] if i + 1 < len(args) else ""
        del args[i:i + 2]
    if len(args) != 1 or panel not in ("human", "model"):
        print(__doc__)
        return 2
    run = Path(args[0])
    pattern, summary, heading, panel_name = (("review*.csv", "summary.md", "人工盲评", "人工") if panel == "human"
                                             else ("model-review*.csv", "summary-model.md", "模型代评（附加列，不作结论）", "模型"))
    scores = {r["case_id"]: r for r in read_csv(run / "scores.csv")}
    token_case = {r["token"]: r["case_id"] for r in read_csv(run / "blind-map.csv")}

    reviews = {}
    reviewers = set()
    for path in sorted(run.glob(pattern)):
        for line, row in enumerate(read_csv(path), start=2):
            where = f"{path.name} 第 {line} 行"
            token = (row.get("token") or "").strip()
            if token not in token_case:
                raise ValueError(f"{where}: 未知令牌 {token!r}")
            raw = [(row.get(k) or "").strip() for k in HUMAN]
            if not any(raw):
                continue
            if not all(raw):
                raise ValueError(f"{where}: 三项分数必须填齐")
            reviewers.add((row.get("reviewer") or "").strip() or path.name)
            values = {k: parse_score(v, where) for k, v in zip(HUMAN, raw)}
            reviews.setdefault(token_case[token], []).append(values)

    if not reviews:
        print(f"还没有填好的评审：{pattern} 里三项分数都为空。")
        return 1

    merged = []
    for case_id in sorted(reviews):
        machine = scores.get(case_id, {})
        human = {k: mean([r[k] for r in reviews[case_id]]) for k in HUMAN}
        human["total"] = sum(human[k] for k in HUMAN)
        merged.append({
            "case": case_id,
            "status": machine.get("status", ""),
            "format": machine.get("format", ""),
            "reviews": len(reviews[case_id]),
            "machine": {k: int(machine[k]) for k in MACHINE if (machine.get(k) or "").strip()},
            "human": human,
        })

    statuses = {}
    for row in scores.values():
        statuses[row["status"]] = statuses.get(row["status"], 0) + 1

    out = [f"# 图文评测汇总：{run.name}（{heading}）", ""]
    out.append("跑批状态：" + "，".join(f"{k} {v}" for k, v in sorted(statuses.items())))
    out.append(f"已评 {len(merged)} 篇，评审 {len(reviewers)} 人。")
    out += ["", "## 每题", "",
            "| 题 | 格式 | 状态 | 综合分 | 点开 | 读完 | 增量 | 人工合计 | 评审数 |",
            "| --- | --- | --- | --- | --- | --- | --- | --- | --- |"]
    for m in merged:
        h = m["human"]
        out.append(f"| {m['case']} | {m['format']} | {m['status']} | {m['machine'].get('combined', '')} | "
                   f"{h['click_intent']:.1f} | {h['read_through']:.1f} | {h['info_gain']:.1f} | "
                   f"{h['total']:.1f} | {m['reviews']} |")

    out += ["", "## 机器分与人工分的相关（Pearson / Spearman）", "",
            "| 机器分 \\ 人工 | 点开 | 读完 | 增量 | 合计 |",
            "| --- | --- | --- | --- | --- |"]
    for mk in MACHINE:
        pairs = [m for m in merged if mk in m["machine"]]
        cells = []
        for hk in HUMAN + ["total"]:
            xs = [m["machine"][mk] for m in pairs]
            ys = [m["human"][hk] for m in pairs]
            cells.append(f"{fmt(pearson(xs, ys))} / {fmt(spearman(xs, ys))}")
        out.append(f"| {mk}（n={len(pairs)}） | " + " | ".join(cells) + " |")

    passed = [m["human"]["total"] for m in merged if m["status"] == "pass"]
    below = [m["human"]["total"] for m in merged if m["status"] == "below_bar"]
    out += ["", "## 过线与未过线", "",
            f"- 过线稿{panel_name}合计均分：{mean(passed):.2f}（n={len(passed)}）" if passed else "- 过线稿：无",
            f"- 未过线稿{panel_name}合计均分：{mean(below):.2f}（n={len(below)}）" if below else "- 未过线稿：无",
            "", "样本少于 3 篇或某列无差异时相关系数记 n/a。"]

    text = "\n".join(out) + "\n"
    (run / summary).write_text(text, encoding="utf-8", newline="\n")
    sys.stdout.buffer.write(text.encode("utf-8"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
