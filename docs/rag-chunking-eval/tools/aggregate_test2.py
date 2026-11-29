#!/usr/bin/env python3
"""확대 test(questions-test2.json) 답변 결과 집계: 벡터 3회 vs 하이브리드 3회.

자동 판정은 결과 JSON 그대로, 사람 확인은 results/human-review-test2.json 의 override 만 반영한다.
보조 분석으로 기존 test 27문항(B1~B3 vs H1~H3, human-review.json)과 합친 값도 계산한다.
사용: python3 -I aggregate_test2.py
출력: results/test2-comparison.json, results/test2-comparison.md
"""
import json
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "results"
ON = RES / "online"
PRICE_IN, PRICE_OUT = 0.15 / 1e6, 0.60 / 1e6

T2 = {f"V{i}": ON / f"test2-answer-vector/answers/recursive_s500_o100-run{i}.json" for i in (1, 2, 3)}
T2 |= {f"H{i}": ON / f"test2-answer-hybrid_rrf/answers/recursive_s500_o100__hybrid_rrf-run{i}.json" for i in (1, 2, 3)}
# 4단계: 운영 ChatService + HybridRetrieval 경로 1회 (있을 때만)
PROD = ON / "test2-answer-prod_hybrid/answers/recursive_s500_o100__prod_hybrid-run1.json"
if PROD.exists():
    T2["P1"] = PROD
OLD = {f"B{i}": ON / f"final-answer-baseline/answers/recursive_s500_o100-run{i}.json" for i in (1, 2, 3)}
OLD |= {f"H{i}": ON / f"final-answer-hybrid/answers/recursive_s500_o100__hybrid_rrf-run{i}.json" for i in (1, 2, 3)}


def load(runs, review_file):
    rev = json.loads((RES / review_file).read_text(encoding="utf-8"))
    over = {(r, o["id"]): o["human"] for o in rev["overrides"] for r in o["runs"]}
    hall = {(r, h["id"]) for h in rev.get("humanHallucinations", []) for r in h["runs"]}
    out = {}
    for run, p in runs.items():
        rows = json.loads(p.read_text(encoding="utf-8"))
        for r in rows:
            r["human"] = over.get((run, r["id"]), r["verdict"])
            r["humanHall"] = (run, r["id"]) in hall
        out[run] = rows
    return out


def pct(n, d):
    return round(100.0 * n / d, 1) if d else None


def block(rows):
    ans = [r for r in rows if r["answerable"]]
    un = [r for r in rows if not r["answerable"]]
    answered = [r for r in ans if not r["refused"]]
    called = [r for r in rows if r["llmCalled"]]
    tin = sum(r.get("inputTokens", 0) for r in called)
    tout = sum(r.get("outputTokens", 0) for r in called)
    warm = sorted(r["totalMs"] for r in rows[1:])
    return {
        "nAnswerable": len(ans), "nUnanswerable": len(un),
        "auto_accuracy": pct(sum(r["verdict"] == "PASS" for r in ans), len(ans)),
        "human_accuracy": pct(sum(r["human"] == "PASS" for r in ans), len(ans)),
        "human_partial": pct(sum(r["human"] == "PARTIAL" for r in ans), len(ans)),
        "human_fail": pct(sum(r["human"] == "FAIL" for r in ans), len(ans)),
        "human_correctRefusal": pct(sum(r["human"] == "PASS" for r in un), len(un)),
        "human_hallucination": pct(sum(r["humanHall"] for r in rows), len(rows)),
        "falseRefusal": pct(sum(r["refused"] for r in ans), len(ans)),
        "evidenceInContext": pct(sum(r["evidenceInContext"] >= 1.0 for r in ans), len(ans)),
        "citation": pct(sum(bool(r["sources"]) for r in answered), len(answered)),
        "inputTokensMean": round(tin / len(called)) if called else 0,
        "costUSD": round(tin * PRICE_IN + tout * PRICE_OUT, 4),
        "warmMedianMs": warm[len(warm) // 2] if warm else None,
        "warmP95Ms": warm[max(0, -(-95 * len(warm) // 100) - 1)] if warm else None,
    }


def majority(runs_rows, qid):
    c = Counter(r["human"] for rows in runs_rows for r in rows if r["id"] == qid)
    return c.most_common(1)[0][0]


SCORE = {"PASS": 2, "PARTIAL": 1, "FAIL": 0}


def per_question(a_rows, b_rows, only_answerable=True):
    ids = [r["id"] for r in a_rows[0] if r["answerable"] or not only_answerable]
    better, worse, detail = [], [], []
    for q in ids:
        va = [next(r["human"] for r in rows if r["id"] == q) for rows in a_rows]
        vb = [next(r["human"] for r in rows if r["id"] == q) for rows in b_rows]
        sa, sb = sum(SCORE[v] for v in va), sum(SCORE[v] for v in vb)
        if sb > sa:
            better.append(q)
        elif sb < sa:
            worse.append(q)
        if va != vb:
            detail.append({"id": q, "vector": va, "hybrid": vb})
    return {"better": better, "worse": worse, "changed": detail}


def main():
    t2 = load(T2, "human-review-test2.json")
    old = load(OLD, "human-review.json")
    V = [r for k in ("V1", "V2", "V3") for r in t2[k]]
    Hh = [r for k in ("H1", "H2", "H3") for r in t2[k]]
    Bo = [r for k in ("B1", "B2", "B3") for r in old[k] if r["split"] == "test"]
    Ho = [r for k in ("H1", "H2", "H3") for r in old[k] if r["split"] == "test"]
    res = {
        "test2": {"vector": block(V), "hybrid": block(Hh)} | ({"prod_hybrid(1회)": block(t2["P1"])} if "P1" in t2 else {}),
        "test_combined": {"vector": block(V + Bo), "hybrid": block(Hh + Ho)},
        "perQuestion_test2": per_question([t2[k] for k in ("V1", "V2", "V3")], [t2[k] for k in ("H1", "H2", "H3")]),
        "perQuestion_test2_unanswerable": per_question([t2[k] for k in ("V1", "V2", "V3")],
                                                       [t2[k] for k in ("H1", "H2", "H3")], only_answerable=False),
    }
    v, h = res["test2"]["vector"], res["test2"]["hybrid"]
    acc = round(h["human_accuracy"] - v["human_accuracy"], 1)
    tok = round(100.0 * (h["inputTokensMean"] / v["inputTokensMean"] - 1), 1)
    res["decision"] = {
        "accuracyDeltaPp(human,test2)": acc,
        "accuracyDeltaPp(auto,test2)": round(h["auto_accuracy"] - v["auto_accuracy"], 1),
        "accuracyDeltaPp(human,combined)": round(res["test_combined"]["hybrid"]["human_accuracy"]
                                                 - res["test_combined"]["vector"]["human_accuracy"], 1),
        "hallucinationNotHigher": h["human_hallucination"] <= v["human_hallucination"],
        "inputTokenIncreasePct": tok,
        "rule_accuracy_ge_5pp": acc >= 5.0,
        "rule_tokens_le_30pct": tok <= 30.0,
    }
    d = res["decision"]
    d["adopt"] = d["rule_accuracy_ge_5pp"] and d["hallucinationNotHigher"] and d["rule_tokens_le_30pct"]
    (RES / "test2-comparison.json").write_text(json.dumps(res, ensure_ascii=False, indent=2), encoding="utf-8")
    md = markdown(res)
    (RES / "test2-comparison.md").write_text(md, encoding="utf-8")
    print(md)


def markdown(res):
    L = ["# 확대 test 비교: 벡터 vs 하이브리드 (각 3회, 사람 확인 기준)\n",
         "기준 문서: 05-hybrid-search-plan.md '추가 검증'. 사람 확인: results/human-review-test2.json\n"]
    cols = [("human_accuracy", "정확도(사람)"), ("auto_accuracy", "정확도(자동)"), ("human_partial", "부분"),
            ("human_fail", "실패"), ("falseRefusal", "잘못된 거부"), ("human_correctRefusal", "올바른 거부"),
            ("human_hallucination", "사실 왜곡"), ("evidenceInContext", "근거 컨텍스트 포함"), ("citation", "출처 표기"),
            ("inputTokensMean", "입력 토큰"), ("warmMedianMs", "warm 중앙값 ms"), ("warmP95Ms", "warm P95 ms"),
            ("costUSD", "비용 USD")]
    for key, title in (("test2", "새 test 93문항(답변 가능 85)"), ("test_combined", "보조: 기존 test 32문항 + 새 93문항")):
        L.append(f"\n## {title}\n")
        L.append("| 방식 | " + " | ".join(c[1] for c in cols) + " |")
        L.append("|---|" + "---|" * len(cols))
        for name in res[key]:
            b = res[key][name]
            L.append(f"| {name} | " + " | ".join(str(b[c[0]]) for c in cols) + " |")
    pq = res["perQuestion_test2"]
    L.append(f"\n## 질문별 변화 (답변 가능 85문항, 3회 점수 합 PASS=2·PARTIAL=1·FAIL=0)\n")
    L.append(f"- 하이브리드가 나은 문항 {len(pq['better'])}개: {', '.join(pq['better'])}")
    L.append(f"- 하이브리드가 나쁜 문항 {len(pq['worse'])}개: {', '.join(pq['worse'])}\n")
    L.append("| 질문 | 벡터 3회 | 하이브리드 3회 |\n|---|---|---|")
    for c in pq["changed"]:
        L.append(f"| {c['id']} | {'·'.join(c['vector'])} | {'·'.join(c['hybrid'])} |")
    pu = res["perQuestion_test2_unanswerable"]
    extra = [c for c in pu["changed"] if c not in pq["changed"]]
    if extra:
        L.append("\n답변 불가 문항 변화\n\n| 질문 | 벡터 3회 | 하이브리드 3회 |\n|---|---|---|")
        for c in extra:
            L.append(f"| {c['id']} | {'·'.join(c['vector'])} | {'·'.join(c['hybrid'])} |")
    d = res["decision"]
    L.append("\n## 사전 판정 규칙: 정확도 +5%p 이상, 사실 왜곡 증가 없음, 입력 토큰 +30% 이내\n")
    L.append("| 정확도 변화(사람, test2) | 정확도 변화(자동, test2) | 정확도 변화(사람, 합산) | 왜곡 증가 없음 | 토큰 변화 | 판정 |")
    L.append("|---|---|---|---|---|---|")
    L.append(f"| {d['accuracyDeltaPp(human,test2)']:+}%p | {d['accuracyDeltaPp(auto,test2)']:+}%p | "
             f"{d['accuracyDeltaPp(human,combined)']:+}%p | {'예' if d['hallucinationNotHigher'] else '아니오'} | "
             f"{d['inputTokenIncreasePct']:+}% | {'채택 기준 충족' if d['adopt'] else '미충족'} |")
    return "\n".join(L) + "\n"


if __name__ == "__main__":
    main()
