"""Round-trip checks on the full pilot, including citations with multiple targets."""
from collections import Counter, defaultdict


def check_incoming(call, decisions):
    def pages(tool, **args):
        rows = []
        for page in range(1, 17):
            result = call(tool, page=page, **args)
            assert result["status"] == "ok" and result["page"] == page
            if page == 1:
                total = result["total"]
            assert result["total"] == total
            assert len(result["results"]) == min(10, total - len(rows))
            rows.extend(result["results"])
            if len(rows) == total:
                break
        assert len({r["rrb"] for r in rows}) == total
        assert rows == sorted(sorted(rows, key=lambda r: r["rrb"]), key=lambda r: r["date"], reverse=True)
        return rows

    law = "find_decisions_by_provision"
    decision = "find_decisions_by_decision"
    expected = defaultdict(Counter)
    exact = defaultdict(set)
    skipped = Counter()
    for source in decisions:
        refs = call("get_decision_references", rrb=source)["references"]
        for ref in refs:
            for target in ref["targets"]:
                if "bgs" in target:
                    key = law, target["bgs"]
                    if "element_id" in target:
                        exact[target["version_id"], target["element_id"]].add(target["target_id"])
                elif ref["kind"] == "Entscheid" and target["rrb"] != source:
                    key = decision, target["rrb"]
                else:
                    skipped[ref["kind"]] += 1
                    continue
                expected[key][source, ref["element_id"], ref["reference_id"], ref["evidence_id"],
                              ref["literal"], ref["status"], target["target_id"],
                              target.get("version_id") if key[0] == law else None,
                              target.get("element_id")] += 1

    assert skipped == {"Gliederungsstelle": 190}
    for rrb in decisions:
        expected.setdefault((decision, rrb), Counter())
    counts = Counter()
    for (tool, value), edges in expected.items():
        args = {"bgs": value} if tool == law else {"rrb": value}
        actual = Counter((row["rrb"], m["element_id"], m["reference_id"], m["evidence_id"],
                          m["literal"], m["status"], m["target_id"], m.get("version_id"),
                          m.get("target_element_id"))
                         for row in pages(tool, **args) for m in row["matches"])
        assert actual == edges, (value, actual - edges, edges - actual)
        counts[tool] += sum(actual.values())
    assert counts == {law: 4432, decision: 48}
    print("Symmetric links", counts, flush=True)

    for (version, element), targets in exact.items():
        matches = [m for r in pages(law, version_id=version, element_id=element) for m in r["matches"]]
        assert all(m["version_id"] == version for m in matches)
        assert {m["target_id"] for m in matches if m["target_element_id"] == element} == targets
    assert sum(map(len, exact.values())) == 3672
    print("Exact BGS elements", len(exact), flush=True)

    pbg = dict(bgs="711.1", kind="Paragraph", number="23", paragraph="4")
    for args, total, links in [(pbg, 5, 11), (dict(pbg, version="LexWork:4287"), 2, 5)]:
        rows = pages(law, **args)
        assert len(rows) == total and sum(len(r["matches"]) for r in rows) == links
        assert call(law, page=2, **args) == dict(status="ok", page=2, total=total, results=[])
    row, = pages(law, bgs="931.72", kind="Paragraph", number="5")
    assert row["rrb"] == "2018/440" and [m["page_from"] for m in row["matches"]] == [13, 20]
    hit = row["matches"][0]
    assert not pages(law, version_id=hit["version_id"], element_id=hit["element_id"])
    row, = pages(decision, rrb="2024/460")
    assert row["rrb"] == "2025/1213"
    match, = row["matches"]
    assert match["parent_number"] == "3.2.2" and match["page_from"] == 9
    evidence = call("get_evidence", evidence_id=match["evidence_id"])
    assert evidence["verified"] and evidence["rrb"] == row["rrb"]
    assert evidence["element_id"] == match["element_id"] and evidence["literal"] == match["literal"]
    assert evidence["end_offset"] - evidence["start_offset"] == len(match["literal"])
    assert 0 < len(evidence["before_text"]) <= 120 and 0 < len(evidence["after_text"]) <= 120
    bare = call("get_evidence", evidence_id=match["evidence_id"], context=0)
    assert bare == dict(evidence, before_text="", after_text="")
    assert call("get_evidence", evidence_id="00000000-0000-0000-0000-000000000000")["status"] == "not_found"
