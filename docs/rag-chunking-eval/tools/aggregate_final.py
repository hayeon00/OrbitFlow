#!/usr/bin/env python3
"""답변 단계 결과에 사람 확인(override)을 적용해 최종 비교표와 그래프(SVG)를 만든다.

자동 판정 값은 결과 JSON 그대로 쓰고, 사람 확인 값은 results/human-review.json 의 override 만 반영한다.
사용: python3 -I aggregate_final.py
출력: results/final-comparison.json, results/final-comparison.md, results/charts/*.svg
"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "results"
ONLINE = RES / "online"
RUNS = {
    "B1": ONLINE / "final-answer-baseline/answers/recursive_s500_o100-run1.json",
    "B2": ONLINE / "final-answer-baseline/answers/recursive_s500_o100-run2.json",
    "B3": ONLINE / "final-answer-baseline/answers/recursive_s500_o100-run3.json",
    "C0": ONLINE / "final-answer-candidates/answers/recursive_s1000_o0-run1.json",
    "C100": ONLINE / "final-answer-candidates/answers/recursive_s1000_o100-run1.json",
    "S1": ONLINE / "final-answer-structure/answers/structure_s500_o100-run1.json",
    "S2": ONLINE / "final-answer-structure-extra/answers/structure_s500_o100-run1.json",
    "S3": ONLINE / "final-answer-structure-extra/answers/structure_s500_o100-run2.json",
    "H1": ONLINE / "final-answer-hybrid/answers/recursive_s500_o100__hybrid_rrf-run1.json",
    "H2": ONLINE / "final-answer-hybrid/answers/recursive_s500_o100__hybrid_rrf-run2.json",
    "H3": ONLINE / "final-answer-hybrid/answers/recursive_s500_o100__hybrid_rrf-run3.json",
}
CONFIGS = {"recursive_s500_o100 (Baseline)": ["B1", "B2", "B3"],
           "recursive_s1000_o0 (후보1)": ["C0"],
           "recursive_s1000_o100 (후보2)": ["C100"],
           # 사후 검증: dev 선정 규칙으로 뽑힌 후보가 아니라 Q44 실패 분석 뒤 추가로 돌린 설정
           "structure_s500_o100 (사후 검증)": ["S1", "S2", "S3"],
           # 05-hybrid-search-plan.md 에서 실행 전 설계·기준 고정
           "recursive_s500_o100 + hybrid_rrf (하이브리드)": ["H1", "H2", "H3"]}
PRICE_IN, PRICE_OUT = 0.15 / 1e6, 0.60 / 1e6


def load():
    review = json.loads((RES / "human-review.json").read_text(encoding="utf-8"))
    over = {}
    for o in review["overrides"]:
        for r in o["runs"]:
            over[(r, o["id"])] = o["human"]
    hall = {(r, h["id"]) for h in review.get("humanHallucinations", []) for r in h["runs"]}
    rows = {}
    for run, path in RUNS.items():
        for r in json.loads(path.read_text(encoding="utf-8")):
            r["run"] = run
            r["humanVerdict"] = over.get((run, r["id"]), r["verdict"])
            r["humanHallucination"] = (run, r["id"]) in hall  # human-review.json humanHallucinations
            rows.setdefault(run, []).append(r)
    return rows


def pct(n, d):
    return round(100.0 * n / d, 1) if d else None


def block(rows):
    ans = [r for r in rows if r["answerable"]]
    un = [r for r in rows if not r["answerable"]]
    b = {"nAnswerable": len(ans), "nUnanswerable": len(un)}
    for key, field in (("auto", "verdict"), ("human", "humanVerdict")):
        b[f"{key}_accuracy"] = pct(sum(r[field] == "PASS" for r in ans), len(ans))
        b[f"{key}_partial"] = pct(sum(r[field] == "PARTIAL" for r in ans), len(ans))
        b[f"{key}_fail"] = pct(sum(r[field] == "FAIL" for r in ans), len(ans))
        b[f"{key}_correctRefusal"] = pct(sum(r[field] == "PASS" for r in un), len(un)) if un else None
    b["auto_hallucination"] = pct(sum(r["hallucination"] for r in rows), len(rows))
    b["human_hallucination"] = pct(sum(r["humanHallucination"] for r in rows), len(rows))
    b["falseRefusal"] = pct(sum(r["refused"] for r in ans), len(ans))
    tot = sum(r["keyFactsTotal"] for r in ans)
    b["auto_keyFactMissing"] = pct(tot - sum(r["keyFactsMatched"] for r in ans), tot)
    b["evidenceInContext"] = pct(sum(r["evidenceInContext"] >= 1.0 for r in ans), len(ans))
    answered = [r for r in ans if not r["refused"]]
    b["citation"] = pct(sum(bool(r["sources"]) for r in answered), len(answered))
    return b


def perf(rows):
    called = [r for r in rows if r["llmCalled"]]
    tin = sum(r.get("inputTokens", 0) for r in called)
    tout = sum(r.get("outputTokens", 0) for r in called)
    warm = sorted(r["totalMs"] for r in rows[1:])
    med = warm[len(warm) // 2]
    p95 = warm[max(0, int(-(-0.95 * len(warm) // 1)) - 1)]
    return {"llmCalls": len(called), "inputTokensMean": round(tin / len(called)), "outputTokensTotal": tout,
            "costUSD": round(tin * PRICE_IN + tout * PRICE_OUT, 4), "coldMs": rows[0]["totalMs"],
            "warmMedianMs": med, "warmP95Ms": p95,
            "contextCharsMean": round(sum(r["contextChars"] for r in called) / len(called))}


def main():
    runs = load()
    out = {}
    for name, keys in CONFIGS.items():
        rows = [r for k in keys for r in runs[k]]
        c = {"runs": keys}
        for subset in ("all", "dev", "test"):
            c[subset] = block([r for r in rows if subset == "all" or r["split"] == subset])
        c["boundary"] = block([r for r in rows if r["boundaryOnBaseline"]])
        c["perf"] = perf(rows)
        out[name] = c
    base = out["recursive_s500_o100 (Baseline)"]
    decision = {}
    for name, c in out.items():
        if "Baseline" in name:
            continue
        acc_pp = round(c["test"]["human_accuracy"] - base["test"]["human_accuracy"], 1)
        tok = round(100.0 * (c["perf"]["inputTokensMean"] / base["perf"]["inputTokensMean"] - 1), 1)
        decision[name] = {
            "testAccuracyDeltaPp(human)": acc_pp,
            "testAccuracyDeltaPp(auto)": round(c["test"]["auto_accuracy"] - base["test"]["auto_accuracy"], 1),
            "testAccuracyRelativeChangePct(human)": round(100.0 * acc_pp / base["test"]["human_accuracy"], 1),
            "hallucinationNotHigher": c["test"]["human_hallucination"] <= base["test"]["human_hallucination"],
            "inputTokenIncreasePct": tok,
            "rule_accuracy_ge_5pp": acc_pp >= 5.0,
            "rule_tokens_le_30pct": tok <= 30.0,
        }
        d = decision[name]
        d["adopt"] = d["rule_accuracy_ge_5pp"] and d["hallucinationNotHigher"] and d["rule_tokens_le_30pct"]
    result = {"configs": out, "decisionRule": "test 정확도 +5%p 이상, 환각률 증가 없음, 입력 토큰 증가 30% 이내 (02-test-plan.md 4.3)",
              "decision": decision}
    (RES / "final-comparison.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    (RES / "final-comparison.md").write_text(markdown(result), encoding="utf-8")
    charts(result)
    print(markdown(result))


def markdown(res):
    L = ["# 최종 답변 비교 (자동 판정 / 사람 확인)\n"]
    for subset in ("all", "dev", "test", "boundary"):
        L.append(f"\n## {subset}\n")
        L.append("| 설정 | 실행 | 정확도 자동 | 정확도 사람 | 부분 사람 | 실패 사람 | 올바른 거부 자동 | 올바른 거부 사람 | 환각 자동 | 환각 사람 | 잘못된 거부 | 근거 컨텍스트 포함 | 출처 표기 |")
        L.append("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
        for name, c in res["configs"].items():
            b = c[subset]
            L.append(f"| {name} | {len(c['runs'])}회 | {b['auto_accuracy']}% | {b['human_accuracy']}% | {b['human_partial']}% | {b['human_fail']}% | "
                     f"{b['auto_correctRefusal']} | {b['human_correctRefusal']} | {b['auto_hallucination']}% | {b['human_hallucination']}% | "
                     f"{b['falseRefusal']}% | {b['evidenceInContext']}% | {b['citation']}% |")
    L.append("\n## 처리 성능·비용\n")
    L.append("| 설정 | LLM 호출 | 입력 토큰 평균 | 출력 토큰 합 | 비용(USD) | cold ms | warm 중앙값 ms | warm P95 ms | 컨텍스트 글자 평균 |")
    L.append("|---|---|---|---|---|---|---|---|---|")
    for name, c in res["configs"].items():
        p = c["perf"]
        L.append(f"| {name} | {p['llmCalls']} | {p['inputTokensMean']} | {p['outputTokensTotal']} | {p['costUSD']} | {p['coldMs']} | {p['warmMedianMs']} | {p['warmP95Ms']} | {p['contextCharsMean']} |")
    L.append(f"\n## 최종 판정 규칙: {res['decisionRule']}\n")
    L.append("| 후보 | test 정확도 변화(사람, %p) | 상대 변화(%) | test 정확도 변화(자동, %p) | 환각 증가 없음 | 입력 토큰 증가(%) | 채택 |")
    L.append("|---|---|---|---|---|---|---|")
    for name, d in res["decision"].items():
        L.append(f"| {name} | {d['testAccuracyDeltaPp(human)']:+} | {d['testAccuracyRelativeChangePct(human)']:+} | {d['testAccuracyDeltaPp(auto)']:+} | "
                 f"{'예' if d['hallucinationNotHigher'] else '아니오'} | {d['inputTokenIncreasePct']:+} | {('규칙 충족(사후 검증, 채택 보류)' if d['adopt'] else '규칙 미충족') if '사후' in name else ('채택' if d['adopt'] else '미채택')} |")
    return "\n".join(L) + "\n"


# ---------------------------------------------------------------- SVG charts

COLORS = ["#2563eb", "#16a34a", "#d97706", "#9333ea", "#dc2626"]


def svg_bar(path, title, groups, series, values, ymax=100, unit="%"):
    """groups: x 라벨, series: 범례, values[s][g]"""
    W, H, L, B, T = 760, 360, 60, 70, 40
    pw, ph = W - L - 20, H - B - T
    gw = pw / len(groups)
    bw = gw * 0.7 / len(series)
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" font-family="sans-serif" font-size="12">',
         f'<rect width="{W}" height="{H}" fill="white"/>',
         f'<text x="{W/2}" y="22" text-anchor="middle" font-size="15" font-weight="bold">{title}</text>']
    for t in range(0, 6):
        y = T + ph - ph * t / 5
        s.append(f'<line x1="{L}" y1="{y}" x2="{W-20}" y2="{y}" stroke="#e5e7eb"/>')
        s.append(f'<text x="{L-6}" y="{y+4}" text-anchor="end">{round(ymax*t/5)}{unit}</text>')
    for gi, g in enumerate(groups):
        x0 = L + gi * gw + gw * 0.15
        for si in range(len(series)):
            v = values[si][gi]
            if v is None:
                continue
            h = ph * v / ymax
            x = x0 + si * bw
            s.append(f'<rect x="{x:.1f}" y="{T+ph-h:.1f}" width="{bw-2:.1f}" height="{h:.1f}" fill="{COLORS[si]}"/>')
            s.append(f'<text x="{x+bw/2-1:.1f}" y="{T+ph-h-4:.1f}" text-anchor="middle" font-size="10">{v}</text>')
        s.append(f'<text x="{L+gi*gw+gw/2:.1f}" y="{T+ph+18}" text-anchor="middle">{g}</text>')
    for si, name in enumerate(series):
        x = L + si * 190
        s.append(f'<rect x="{x}" y="{H-24}" width="12" height="12" fill="{COLORS[si]}"/>')
        s.append(f'<text x="{x+16}" y="{H-14}">{name}</text>')
    s.append("</svg>")
    path.write_text("\n".join(s), encoding="utf-8")


def svg_lines(path, title, xs, series, values, ymin=50, ymax=100, xlabel="청크 크기(문자)"):
    W, H, L, B, T = 760, 380, 60, 80, 40
    pw, ph = W - L - 30, H - B - T
    def px(i): return L + pw * i / (len(xs) - 1)
    def py(v): return T + ph - ph * (v - ymin) / (ymax - ymin)
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" font-family="sans-serif" font-size="12">',
         f'<rect width="{W}" height="{H}" fill="white"/>',
         f'<text x="{W/2}" y="22" text-anchor="middle" font-size="15" font-weight="bold">{title}</text>']
    for t in range(0, 6):
        v = ymin + (ymax - ymin) * t / 5
        s.append(f'<line x1="{L}" y1="{py(v)}" x2="{W-30}" y2="{py(v)}" stroke="#e5e7eb"/>')
        s.append(f'<text x="{L-6}" y="{py(v)+4}" text-anchor="end">{round(v)}%</text>')
    for i, x in enumerate(xs):
        s.append(f'<text x="{px(i)}" y="{T+ph+18}" text-anchor="middle">{x}</text>')
    s.append(f'<text x="{W/2}" y="{T+ph+36}" text-anchor="middle">{xlabel}</text>')
    for si, name in enumerate(series):
        pts = " ".join(f"{px(i):.1f},{py(v):.1f}" for i, v in enumerate(values[si]))
        s.append(f'<polyline points="{pts}" fill="none" stroke="{COLORS[si]}" stroke-width="2"/>')
        for i, v in enumerate(values[si]):
            s.append(f'<circle cx="{px(i):.1f}" cy="{py(v):.1f}" r="3.5" fill="{COLORS[si]}"/>')
        x = L + si * 170
        s.append(f'<rect x="{x}" y="{H-24}" width="12" height="12" fill="{COLORS[si]}"/>')
        s.append(f'<text x="{x+16}" y="{H-14}">{name}</text>')
    s.append("</svg>")
    path.write_text("\n".join(s), encoding="utf-8")


def charts(res):
    out = RES / "charts"
    out.mkdir(exist_ok=True)
    retr = json.loads((ONLINE / "final/retrieval-summary.json").read_text(encoding="utf-8"))
    by = {c["config"]: c for c in retr["configs"]}
    sizes = [200, 300, 500, 800, 1000]
    for metric, title, fname in (("contextAllEvidence", "LLM 컨텍스트 전체근거율 (dev, 31문항)", "retrieval-context-dev.svg"),
                                  ("allEvidence@5", "검색 Top-5 전체근거율 (dev, 31문항)", "retrieval-top5-dev.svg")):
        vals = []
        for pct_ in (0, 10, 20):
            vals.append([round(100 * by[f"recursive_s{s}_o{s*pct_//100}"]["dev"][metric], 1) for s in sizes])
        svg_lines(out / fname, title, sizes, ["overlap 0%", "overlap 10%", "overlap 20%"], vals)
    names = list(res["configs"])
    short = ["500/100 Baseline", "1000/0 후보1", "1000/100 후보2", "structure 500/100 사후", "500/100 하이브리드"]
    svg_bar(out / "answer-accuracy-test.svg", "test 답변 가능 27문항 정확도: 자동 판정 vs 사람 확인", short,
            ["자동 판정", "사람 확인"],
            [[res["configs"][n]["test"]["auto_accuracy"] for n in names],
             [res["configs"][n]["test"]["human_accuracy"] for n in names]])
    svg_bar(out / "cost-vs-quality.svg", "입력 토큰 평균(천 단위)과 출처 표기율", short,
            ["입력 토큰 평균(천)", "출처 표기율(%)"],
            [[round(res["configs"][n]["perf"]["inputTokensMean"] / 1000, 1) for n in names],
             [res["configs"][n]["all"]["citation"] for n in names]], ymax=100, unit="")


if __name__ == "__main__":
    main()
