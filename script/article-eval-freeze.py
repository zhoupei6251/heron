#!/usr/bin/env python3
"""冻结图文评测集的非新闻证据：只抓原始数据，不做推断。

产物写到 ruoyi-modules/ruoyi-heron/src/test/resources/article-eval/evidence/<id>.json。
- dataset / trend：DatasetSnapshot.Spec 同名字段 + 原始行；dataset/1 与 trend/1 由跑批用生产代码组装，
  这里不重算 facts、不判趋势，避免与生产口径漂移。
- knowledge_pack：中文维基条目纯文本（简体），带修订号与出处链接，授权 CC BY-SA 4.0。

已冻结的文件默认不覆盖（基线要可比）；换数据请新增 id。--force 只用于尚未进入任何基线的题。
用法：python script/article-eval-freeze.py [--force] [id ...]
"""
import hashlib
import json
import sys
import time
import urllib.parse
import urllib.request
from datetime import date, datetime, timezone
from pathlib import Path

UA = "heron-article-eval/1 (https://github.com/; evidence freeze)"
OUT = Path(__file__).resolve().parent.parent / "ruoyi-modules/ruoyi-heron/src/test/resources/article-eval/evidence"


def get_json(url, retries=3):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "application/json"})
            with urllib.request.urlopen(req, timeout=60) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except Exception as e:  # 网络抖动重试；三次都失败直接报错，不写半份证据
            last = e
            time.sleep(2 * (attempt + 1))
    raise RuntimeError(f"取数失败 {url}: {last}")


def now_iso():
    return datetime.now(timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def series(case_id, source_type, title, spec, rows, note):
    if len(rows) < 8:
        raise RuntimeError(f"{case_id}: 只有 {len(rows)} 行，少于趋势/数据故事的最低样本")
    return {
        "id": case_id, "sourceType": source_type, "title": title,
        "retrievedAt": now_iso(), "spec": spec, "rows": rows, "note": note,
    }


def spec(key, name, url, metric_key, label, unit, precision, cadence):
    return {"sourceKey": key, "sourceName": name, "sourceUrl": url, "metricKey": metric_key,
            "metricLabel": label, "unit": unit, "precision": precision, "cadence": cadence,
            "shape": "wide", "columns": ["date", "value"]}


# ---------- dataset ----------

def usgs_m6_same_window(case_id, title):
    rows = []
    for year in range(2000, 2027):
        q = urllib.parse.urlencode({"starttime": f"{year}-01-01", "endtime": f"{year}-12-14",
                                    "minmagnitude": 6, "format": "geojson"})
        rows.append([str(year), get_json(f"https://earthquake.usgs.gov/fdsnws/event/1/count?{q}")["count"]])
    return series(case_id, "dataset", title,
                  spec("usgs-m6-ytd", "美国地质调查局（USGS）地震目录", "https://earthquake.usgs.gov/fdsnws/event/1/",
                       "m6_count_jan1_dec13", "每年 1 月 1 日至 12 月 13 日全球 6 级及以上地震次数", "次", 0, "annual"),
                  rows, "每年取同一时间窗（1 月 1 日至 12 月 13 日，UTC），2026 年与往年可直接比较；震级为 USGS 目录震级。")


def beijing_dec_week(case_id, title):
    q = urllib.parse.urlencode({"latitude": 39.9042, "longitude": 116.4074, "start_date": "1996-12-01",
                                "end_date": "2026-12-07", "daily": "temperature_2m_mean", "timezone": "Asia/Shanghai"})
    data = get_json(f"https://archive-api.open-meteo.com/v1/archive?{q}")
    by_year = {}
    for day, value in zip(data["daily"]["time"], data["daily"]["temperature_2m_mean"]):
        d = date.fromisoformat(day)
        if d.month == 12 and d.day <= 7 and value is not None:
            by_year.setdefault(d.year, []).append(value)
    rows = [[str(y), round(sum(v) / len(v), 1)] for y, v in sorted(by_year.items()) if len(v) == 7]
    return series(case_id, "dataset", title,
                  spec("openmeteo-beijing-dec1-7", "Open-Meteo 历史天气（ERA5 再分析）", "https://open-meteo.com/en/docs/historical-weather-api",
                       "beijing_dec1_7_mean_temp", "北京 12 月 1-7 日日均气温的平均值", "°C", 1, "annual"),
                  rows, "再分析格点数据（北京城区坐标），不是气象站实测；只收 7 天齐全的年份。")


def fx_daily(case_id, title, base, quote, key, label, unit, precision, scale=1):
    data = get_json(f"https://api.frankfurter.dev/v1/2026-01-02..2026-12-11?base={base}&symbols={quote}")
    rows = [[day, round(rates[quote] * scale, precision)] for day, rates in sorted(data["rates"].items())]
    return series(case_id, "dataset", title,
                  spec(key, "欧洲央行参考汇率（经 Frankfurter 发布）", "https://frankfurter.dev/",
                       f"{base.lower()}_{quote.lower()}", label, unit, precision, "daily"),
                  rows, "欧洲央行每个工作日一次的参考汇率，不是银行柜台牌价；周末与假日无数据。")


# ---------- trend ----------

def canonical_title(article):
    """浏览统计按规范标题记数、不跟随重定向；简体名常是重定向，先解析到规范标题。"""
    q = urllib.parse.urlencode({"action": "query", "titles": article, "redirects": 1,
                                "format": "json", "formatversion": 2})
    page = get_json(f"https://zh.wikipedia.org/w/api.php?{q}")["query"]["pages"][0]
    if page.get("missing"):
        raise RuntimeError(f"维基条目不存在 {article}")
    return page["title"]


def pageviews(case_id, title, article, granularity, start, end, label):
    path = urllib.parse.quote(canonical_title(article).replace(" ", "_"), safe="")
    data = get_json("https://wikimedia.org/api/rest_v1/metrics/pageviews/per-article/zh.wikipedia/"
                    f"all-access/user/{path}/{granularity}/{start}/{end}")
    rows = []
    for item in data["items"]:
        ts = item["timestamp"]
        day = f"{ts[0:4]}-{ts[4:6]}" if granularity == "monthly" else f"{ts[0:4]}-{ts[4:6]}-{ts[6:8]}"
        rows.append([day, item["views"]])
    return series(case_id, "trend", title,
                  spec(f"zhwiki-pv-{hashlib.sha1(article.encode()).hexdigest()[:8]}", "维基媒体页面浏览统计（中文维基百科）",
                       f"https://zh.wikipedia.org/wiki/{path}", "pageviews", label, "次", 0, granularity),
                  rows, "中文维基百科条目「" + article + "」的真人浏览量（不含爬虫），只代表关注度，不代表搜索量或实际发生量。")


# ---------- knowledge ----------

def wiki_pack(case_id, title, articles, max_chars=2800):
    entries = []
    for article in articles:
        q = urllib.parse.urlencode({"action": "query", "prop": "extracts|revisions", "explaintext": 1,
                                    "rvprop": "ids", "titles": article, "format": "json", "variant": "zh-cn",
                                    "redirects": 1, "formatversion": 2})
        page = get_json(f"https://zh.wikipedia.org/w/api.php?{q}")["query"]["pages"][0]
        if page.get("missing"):
            raise RuntimeError(f"{case_id}: 维基条目不存在 {article}")
        text = trim(page["extract"], max_chars)
        revid = page["revisions"][0]["revid"]
        # 条目标题按请求的简体名展示；entryId 记维基规范标题（可能是繁体），回查以修订号为准。
        entries.append({"entryId": f"zhwiki:{page['title']}", "version": f"rev{revid}",
                        "citationUrl": f"https://zh.wikipedia.org/w/index.php?oldid={revid}",
                        "title": article, "plain": text})
    return {"id": case_id, "sourceType": "knowledge_pack", "title": title, "retrievedAt": now_iso(),
            "packageId": f"zhwiki-{case_id}", "license": "CC BY-SA 4.0",
            "originUrl": "https://zh.wikipedia.org/", "entries": entries,
            "note": "中文维基百科条目纯文本（简体），按修订号冻结；只截取开头若干段，参考文献与外部链接段落已去掉。"}


def trim(text, max_chars):
    keep = []
    for para in text.split("\n"):
        para = para.strip()
        if not para:
            continue
        if para.startswith("==") and any(s in para for s in ("参考", "参見", "参见", "外部链接", "注释", "延伸阅读")):
            break
        if sum(len(p) for p in keep) + len(para) > max_chars and keep:
            break
        keep.append(para)
    return "\n".join(keep)


CASES = {
    "d01": lambda: usgs_m6_same_window("d01", "今年全球 6 级以上地震多不多？拿 27 年同期数据比一比"),
    "d02": lambda: beijing_dec_week("d02", "北京今年 12 月头一周冷不冷？和过去 30 年比一比"),
    "d03": lambda: fx_daily("d03", "日元这一年怎么走的？100 元人民币能换多少日元", "CNY", "JPY",
                            "ecb-cny-jpy-2026", "100 元人民币可兑换的日元", "日元", 1, scale=100),
    "d04": lambda: fx_daily("d04", "美元兑人民币这一年怎么走的", "USD", "CNY",
                            "ecb-usd-cny-2026", "1 美元可兑换的人民币", "元", 4),
    "t01": lambda: pageviews("t01", "《GTA 6》的关注度这几个月怎么变了", "侠盗猎车手VI", "daily",
                             "20260816", "20261213", "中文维基「侠盗猎车手VI」日浏览量"),
    "t02": lambda: pageviews("t02", "流感季来了吗？从三年的关注度看今年的流感", "流行性感冒", "monthly",
                             "2023120100", "2026113000", "中文维基「流行性感冒」月浏览量"),
    "t03": lambda: pageviews("t03", "最近关注黄金的人变多了吗", "黄金", "daily",
                             "20260816", "20261213", "中文维基「黄金」日浏览量"),
    "t04": lambda: pageviews("t04", "滑雪季到了：一年里关注滑雪的人什么时候最多", "滑雪", "monthly",
                             "2023120100", "2026113000", "中文维基「滑雪」月浏览量"),
    "k01": lambda: wiki_pack("k01", "冬至为什么重要？它的来历和习俗", ["冬至"]),
    "k02": lambda: wiki_pack("k02", "充电宝为什么会自燃？锂电池热失控是怎么回事", ["锂离子电池", "移动电源"]),
    "k03": lambda: wiki_pack("k03", "震级和烈度有什么不一样", ["矩震级", "里氏地震规模", "地震烈度"]),
    "k04": lambda: wiki_pack("k04", "流感和普通感冒怎么区分", ["流行性感冒", "普通感冒"]),
}


def main(argv):
    force = "--force" in argv
    ids = [a for a in argv if not a.startswith("--")] or list(CASES)
    OUT.mkdir(parents=True, exist_ok=True)
    for case_id in ids:
        target = OUT / f"{case_id}.json"
        if target.exists() and not force:
            print(f"{case_id}: 已冻结，跳过")
            continue
        doc = CASES[case_id]()
        target.write_text(json.dumps(doc, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
        size = len(doc.get("rows", doc.get("entries", [])))
        print(f"{case_id}: {doc['sourceType']} {size} 条 -> {target.name}")


if __name__ == "__main__":
    main(sys.argv[1:])
