#!/usr/bin/env python3
"""매뉴얼 Markdown 원본을 HTML 로 변환한다 (표준 라이브러리만 사용).

지원 문법: 제목(#), 표(|), 순서/비순서 목록(들여쓰기 2칸 중첩), 문단, 구분선(---), `코드`.
매뉴얼은 이 문법만 사용하므로 별도 Markdown 라이브러리 없이 재현 가능하게 변환한다.

사용: python3 md_to_html.py input.md output.html
"""
import html
import re
import sys

CSS = """
body { font-family: 'Apple SD Gothic Neo', 'Malgun Gothic', sans-serif; font-size: 10.5pt;
       line-height: 1.6; margin: 18mm; color: #111; }
h1 { font-size: 20pt; } h2 { font-size: 15pt; margin-top: 18pt; border-bottom: 1px solid #999; }
h3 { font-size: 12.5pt; margin-top: 12pt; } h4 { font-size: 11pt; }
table { border-collapse: collapse; margin: 6pt 0; width: 100%; }
th, td { border: 1px solid #888; padding: 3pt 5pt; vertical-align: top; text-align: left; }
th { background: #eee; }
code { font-family: Menlo, monospace; }
"""


def inline(text: str) -> str:
    out = html.escape(text, quote=False)
    return re.sub(r"`([^`]+)`", r"<code>\1</code>", out)


def convert(md: str) -> str:
    lines = md.split("\n")
    body = []
    i = 0
    para = []

    def flush_para():
        if para:
            body.append("<p>" + "<br>".join(inline(p) for p in para) + "</p>")
            para.clear()

    while i < len(lines):
        line = lines[i]
        stripped = line.strip()
        if not stripped:
            flush_para()
            i += 1
            continue
        m = re.match(r"^(#{1,6})\s+(.*)$", stripped)
        if m:
            flush_para()
            level = len(m.group(1))
            body.append(f"<h{level}>{inline(m.group(2))}</h{level}>")
            i += 1
            continue
        if stripped == "---":
            flush_para()
            body.append("<hr>")
            i += 1
            continue
        if stripped.startswith("|"):
            flush_para()
            rows = []
            while i < len(lines) and lines[i].strip().startswith("|"):
                rows.append(lines[i].strip())
                i += 1
            cells = [[c.strip() for c in r.strip("|").split("|")] for r in rows]
            header, data = cells[0], [r for r in cells[1:] if not all(re.fullmatch(r":?-+:?", c) for c in r)]
            t = ["<table><thead><tr>" + "".join(f"<th>{inline(c)}</th>" for c in header) + "</tr></thead><tbody>"]
            for r in data:
                t.append("<tr>" + "".join(f"<td>{inline(c)}</td>" for c in r) + "</tr>")
            t.append("</tbody></table>")
            body.append("".join(t))
            continue
        if re.match(r"^\s*(-|\d+\.)\s+", line):
            flush_para()
            items = []
            while i < len(lines) and re.match(r"^\s*(-|\d+\.)\s+", lines[i]):
                lm = re.match(r"^(\s*)(-|\d+\.)\s+(.*)$", lines[i])
                items.append((len(lm.group(1)) // 2, lm.group(2) != "-", lm.group(3)))
                i += 1
            body.append(render_list(items))
            continue
        para.append(stripped)
        i += 1
    flush_para()
    title = re.search(r"^#\s+(.*)$", md, re.M)
    return ("<!doctype html><html lang='ko'><head><meta charset='utf-8'>"
            f"<title>{html.escape(title.group(1) if title else 'manual')}</title>"
            f"<style>{CSS}</style></head><body>" + "\n".join(body) + "</body></html>")


def render_list(items):
    out = []
    stack = []  # (depth, ordered)
    for depth, ordered, text in items:
        while stack and stack[-1][0] > depth:
            out.append("</li></ol>" if stack.pop()[1] else "</li></ul>")
        if stack and stack[-1][0] == depth:
            out.append("</li>")
        else:
            out.append("<ol>" if ordered else "<ul>")
            stack.append((depth, ordered))
        out.append("<li>" + inline(text))
    while stack:
        out.append("</li></ol>" if stack.pop()[1] else "</li></ul>")
    return "".join(out)


if __name__ == "__main__":
    src, dst = sys.argv[1], sys.argv[2]
    with open(src, encoding="utf-8") as f:
        md = f.read()
    with open(dst, "w", encoding="utf-8") as f:
        f.write(convert(md))
