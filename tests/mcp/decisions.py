"""Check exact decision and consideration filters."""


def check_decisions(call):
    def find(**args):
        return call("find_decisions_by_decision", **args)

    court = dict(court="Bundesgericht", decision_number="1C_180/2022")
    for filters, count, pages in [({}, 15, [6, 128, 139]), ({"consideration": "3.1.2"}, 13, [6])]:
        first = find(**court, **filters)
        assert first["total"] == 13 and first["total_matches"] == count
        assert len(first["results"]) == 10
        for rrb in ("2024/460", "2024/541"):
            row, = [r for r in first["results"] if r["rrb"] == rrb]
            match, = row["matches"]
            assert match["number"] == "3.2.1.1" and match["page_from"] == 7
            item, = match["considerations"]
            assert item["number"] == "3.1.2" and item["literal"] == "E. 3.1.2"
            for source in (item, match):
                proof = call("get_evidence", evidence_id=source["evidence_id"])
                assert proof["verified"] and proof["rrb"] == rrb and proof["literal"] == source["literal"]
        last = find(**court, **filters, page=2)["results"][-1]
        assert last["rrb"] == "2024/260" and [m["page_from"] for m in last["matches"]] == pages
        assert all(not m["considerations"] for m in last["matches"][1:])
        assert find(**court, **filters, page=3) == dict(status="ok", total=13, total_matches=count,
                                                       page=3, results=[])
    for args in [dict(court, consideration="3.1"), dict(court, consideration="3.1.20"),
                 dict(court, court="Bundesverwaltungsgericht"), dict(rrb="2024/460", consideration="3.1.2")]:
        assert find(**args)["total_matches"] == 0
    bge = dict(collection="BGE", volume=106, division="Ia", page_number=70)
    assert find(**bge)["total_matches"] == 54
    assert find(**bge) == find(**dict(bge, division="la"))
    assert find(**dict(bge, page_number=71))["total_matches"] == 4
    assert find(collection="BVGE", year=2012, number="13", consideration="3.2.4")["total_matches"] == 1
    assert find(collection="SOG", year=1996, number="29")["total_matches"] == 6
    print("OK exact decision and consideration filters, evidence and pagination")
