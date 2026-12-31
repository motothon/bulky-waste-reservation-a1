#!/usr/bin/env python3
"""CI のレポートを、CSS を埋め込んだ単一の .html と Job Summary 用の Markdown に変換する。

使い方:
  python3 ci/report.py tests   <出力.html> <surefire/junit の XML を含むディレクトリ...>
  python3 ci/report.py jacoco  <出力.html> <jacoco.xml...>
  python3 ci/report.py pit     <出力.html> <mutations.xml...>
Markdown は標準出力に書く（$GITHUB_STEP_SUMMARY へ追記する）。
"""
import glob
import html
import os
import sys
import xml.etree.ElementTree as ET

CSS = """
body{font-family:system-ui,'Noto Sans JP',sans-serif;margin:24px;color:#1f2328}
h1{font-size:20px}h2{font-size:16px;margin-top:24px}
table{border-collapse:collapse;margin:8px 0;font-size:13px}
th,td{border:1px solid #d0d7de;padding:4px 8px;text-align:left;vertical-align:top}
th{background:#f6f8fa}.ng{color:#cf222e;font-weight:bold}.ok{color:#1a7f37}
pre{white-space:pre-wrap;background:#f6f8fa;padding:8px;font-size:12px;max-height:240px;overflow:auto}
"""


def page(title, body):
    return (f"<!doctype html><html lang='ja'><head><meta charset='utf-8'><title>{html.escape(title)}</title>"
            f"<style>{CSS}</style></head><body><h1>{html.escape(title)}</h1>{body}</body></html>")


def table(headers, rows):
    head = "".join(f"<th>{html.escape(h)}</th>" for h in headers)
    body = "".join("<tr>" + "".join(f"<td>{c}</td>" for c in r) + "</tr>" for r in rows)
    return f"<table><tr>{head}</tr>{body}</table>"


def md_table(headers, rows):
    out = ["| " + " | ".join(headers) + " |", "|" + "---|" * len(headers)]
    out += ["| " + " | ".join(str(c) for c in r) + " |" for r in rows]
    return "\n".join(out)


def tests(out, dirs):
    suites = []
    for d in dirs:
        suites += glob.glob(os.path.join(d, "**", "*.xml"), recursive=True)
    cases, totals = [], {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
    by_suite = []
    for f in sorted(suites):
        try:
            root = ET.parse(f).getroot()
        except ET.ParseError:
            continue
        for s in ([root] if root.tag == "testsuite" else root.findall(".//testsuite")):
            n = {k: int(float(s.get(k, 0) or 0)) for k in totals}
            if s.find("testcase") is None:
                continue
            for k in totals:
                totals[k] += n[k]
            by_suite.append((s.get("name", f), n, s.get("time", "")))
            for c in s.findall("testcase"):
                bad = c.find("failure") if c.find("failure") is not None else c.find("error")
                state = "失敗" if bad is not None else ("スキップ" if c.find("skipped") is not None else "成功")
                cases.append((s.get("name", ""), c.get("name", ""), state, "" if bad is None else (bad.get("message") or bad.text or "")))
    passed = totals["tests"] - totals["failures"] - totals["errors"] - totals["skipped"]
    summary_rows = [[passed, totals["failures"] + totals["errors"], totals["skipped"], totals["tests"]]]
    failed = [c for c in cases if c[2] == "失敗"]
    body = table(["成功", "失敗", "スキップ", "合計"], summary_rows)
    body += "<h2>失敗した試験</h2>" + (table(["クラス", "試験", "内容"], [[html.escape(a), html.escape(b), f"<pre>{html.escape(d)}</pre>"] for a, b, _, d in failed]) if failed else "<p class='ok'>なし</p>")
    body += "<h2>クラスごと</h2>" + table(["クラス", "成功", "失敗", "スキップ", "秒"], [
        [html.escape(name), n["tests"] - n["failures"] - n["errors"] - n["skipped"], n["failures"] + n["errors"], n["skipped"], t]
        for name, n, t in by_suite])
    body += "<h2>全試験</h2>" + table(["クラス", "試験", "結果"], [[html.escape(a), html.escape(b), c] for a, b, c, _ in cases])
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(page("試験結果", body))
    md = ["### 試験結果", md_table(["成功", "失敗", "スキップ", "合計"], summary_rows)]
    if failed:
        md += ["", "**失敗した試験**", md_table(["クラス", "試験"], [[a, b] for a, b, _, _ in failed[:20]])]
    print("\n".join(md) + "\n")
    return 1 if failed else 0


def jacoco(out, files):
    classes, uncovered, total = [], [], {"BRANCH": [0, 0], "LINE": [0, 0]}
    for f in files:
        root = ET.parse(f).getroot()
        module = root.get("name")
        for c in root.findall("counter"):
            if c.get("type") in total:
                total[c.get("type")][0] += int(c.get("missed"))
                total[c.get("type")][1] += int(c.get("covered"))
        for pkg in root.findall("package"):
            for cls in pkg.findall("class"):
                b = next((c for c in cls.findall("counter") if c.get("type") == "BRANCH"), None)
                if b is None:
                    continue
                m, cv = int(b.get("missed")), int(b.get("covered"))
                classes.append((f"{module}:{cls.get('name').replace('/', '.')}", m, cv))
            for sf in pkg.findall("sourcefile"):
                for line in sf.findall("line"):
                    if int(line.get("mb", 0)) > 0:
                        uncovered.append((f"{pkg.get('name').replace('/', '.')}/{sf.get('name')}", line.get("nr"), line.get("mb"), line.get("cb")))

    def pct(m, c):
        return "-" if m + c == 0 else f"{100 * c / (m + c):.1f}%"

    low = sorted([c for c in classes if c[1] > 0], key=lambda c: (c[2] / (c[1] + c[2]), -c[1]))[:10]
    rows_total = [[pct(*total["BRANCH"]), pct(*total["LINE"])]]
    body = table(["分岐カバレッジ", "行カバレッジ"], rows_total)
    body += "<h2>分岐カバレッジが低いクラス（上位10）</h2>" + table(["クラス", "未通過の分岐", "通過した分岐", "割合"], [[html.escape(n), m, c, pct(m, c)] for n, m, c in low])
    body += "<h2>未通過の分岐がある行（要テスト追加か許容かを判断する）</h2>" + table(["ファイル", "行", "未通過", "通過"], [[html.escape(a), b, c, d] for a, b, c, d in uncovered])
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(page("カバレッジ（JaCoCo）", body))
    md = ["### カバレッジ（JaCoCo）", md_table(["分岐カバレッジ", "行カバレッジ"], rows_total), "",
          "**分岐カバレッジが低いクラス（上位5）**", md_table(["クラス", "未通過", "通過", "割合"], [[n, m, c, pct(m, c)] for n, m, c in low[:5]]) if low else "なし（未通過の分岐なし）",
          "", "**未通過の分岐がある箇所（先頭10）**", md_table(["ファイル", "行", "未通過", "通過"], uncovered[:10]) if uncovered else "なし"]
    print("\n".join(md) + "\n")
    return 0


def pit(out, files):
    muts = []
    for f in files:
        for m in ET.parse(f).getroot().findall("mutation"):
            muts.append((m.get("status"), m.findtext("mutatedClass"), m.findtext("mutatedMethod"), m.findtext("lineNumber"),
                         m.findtext("mutator", "").split(".")[-1], m.findtext("description")))
    counts = {}
    for m in muts:
        counts[m[0]] = counts.get(m[0], 0) + 1
    killed = counts.get("KILLED", 0) + counts.get("TIMEOUT", 0)
    score = "-" if not muts else f"{100 * killed / len(muts):.1f}%"
    alive = [m for m in muts if m[0] in ("SURVIVED", "NO_COVERAGE")]
    rows = [[len(muts), killed, counts.get("SURVIVED", 0), counts.get("NO_COVERAGE", 0), score]]
    note = ("<p>生き残った変異は A（試験の不足: 試験を足す）/ B（等価変異: 振る舞いが変わらない）/ C（許容: 業務上の影響なし）に"
            "人が分類する。試験を通すためだけの書き換え（ゲーミング）はしない。</p>")
    body = table(["変異", "検出", "生存", "未到達", "検出率"], rows) + note
    body += "<h2>生存・未到達の変異</h2>" + table(["状態", "クラス", "メソッド", "行", "変異", "内容", "分類"], [[a, html.escape(b), html.escape(c), d, e, html.escape(f), "要分類"] for a, b, c, d, e, f in alive])
    with open(out, "w", encoding="utf-8") as fh:
        fh.write(page("ミューテーション試験（PIT）", body))
    md = ["### ミューテーション試験（PIT）", md_table(["変異", "検出", "生存", "未到達", "検出率"], rows)]
    if alive:
        md += ["", "**生存・未到達（A/B/C は人が分類）**", md_table(["状態", "クラス", "行", "内容"], [[a, b, d, f] for a, b, c, d, e, f in alive[:15]])]
    print("\n".join(md) + "\n")
    return 0


if __name__ == "__main__":
    kind, output, inputs = sys.argv[1], sys.argv[2], sys.argv[3:]
    sys.exit({"tests": tests, "jacoco": jacoco, "pit": pit}[kind](output, inputs))
