#!/usr/bin/env python3
"""질문 데이터셋 검증.

1. 모든 근거 인용(quote)이 매뉴얼 원문(공백 정규화)에 정확히 한 번 나오는지
2. 매뉴얼 SHA-256 이 데이터셋에 기록된 값과 같은지
3. 질문 유형·split 분포
4. (선택) 청크 파일을 주면 각 근거가 단일 청크에 완전히 들어가는지 = 경계 여부

사용: [RAG_CHUNK_DATASET=dataset/questions-test2.json] python3 -I validate_dataset.py [chunks.json]
"""
import collections
import os
import hashlib
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def norm(s: str) -> str:
    return re.sub(r"\s+", " ", s).strip()


def main():
    ds = json.loads((ROOT / os.environ.get("RAG_CHUNK_DATASET", "dataset/questions.json")).read_text(encoding="utf-8"))
    manual_path = ROOT.parent.parent / ds["manual"]
    raw = manual_path.read_bytes()
    sha = hashlib.sha256(raw).hexdigest()
    src = norm(raw.decode("utf-8"))
    problems = []
    if sha != ds["manualSha256"]:
        problems.append(f"manual sha mismatch: {sha} != {ds['manualSha256']}")

    chunks = None
    if len(sys.argv) > 1:
        chunks = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))["chunks"]

    types = collections.Counter()
    splits = collections.Counter()
    boundary = []
    ids = set()
    for q in ds["questions"]:
        if q["id"] in ids:
            problems.append(f"duplicate id {q['id']}")
        ids.add(q["id"])
        types[q["type"]] += 1
        splits[(q["split"], q["answerable"])] += 1
        if q["answerable"] and not q["evidence"]:
            problems.append(f"{q['id']}: answerable but no evidence")
        for ev in q["evidence"]:
            qt = norm(ev["quote"])
            n = src.count(qt)
            if n != 1:
                problems.append(f"{q['id']}: quote occurs {n} times: {qt[:60]}")
                continue
            start = src.index(qt)
            end = start + len(qt)
            if chunks is not None:
                inside = [c["index"] for c in chunks if c["start"] <= start and c["end"] >= end and c["start"] >= 0]
                touching = [c["index"] for c in chunks if c["start"] < end and c["end"] > start]
                partial = [i for i in touching if i not in inside]
                if not inside:
                    boundary.append((q["id"], q["type"], "CROSSES", touching, qt[:50]))
                elif partial:
                    # 일부 청크에는 잘려서 들어가고, 다른 청크에만 온전히 들어감 = 경계에 걸친 정보
                    boundary.append((q["id"], q["type"], "ON_BOUNDARY", {"whole": inside, "cut": partial}, qt[:50]))
    print("questions:", len(ds["questions"]))
    print("types:", dict(types))
    print("split x answerable:", dict(splits))
    if chunks is not None:
        print("\nevidence spans NOT contained in a single chunk (boundary):")
        for b in boundary:
            print("  ", b)
    print("\nproblems:" if problems else "\nno problems")
    for p in problems:
        print("  ", p)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
