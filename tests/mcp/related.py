"""Check related decisions and sections through MCP."""


def check_related(call):
    origin = "2024/460"
    docs = call("related_decisions", rrb=origin, limit=3)["results"]
    assert [r["rrb"] for r in docs] == ["2023/1123", "2022/1663", "2026/1476"]
    assert [r["shared_count"] for r in docs] == [25, 18, 13]
    assert docs[0]["idf_score"] == 63.1004 and len(docs[0]["shared"]) == 5
    assert all(set(t) == {"target", "idf"} for r in docs for t in r["shared"])
    assert call("related_decisions", rrb="2024/99999")["status"] == "not_found"
    args = dict(rrb=origin, number="3.2.2.3", limit=3)
    source = call("related_sections", **args)
    assert [r["similarity"] for r in source["results"]] == [0.8366, 0.8366, 0.7318]
    assert source == call("related_sections", rrb=origin, element_id=source["element_id"], limit=3)
    assert call("related_sections", rrb="2022/1248", number="b")["status"] == "ambiguous_element"
    first = call("related_sections", **args, include_evidence=True)["results"][0]
    assert first["number"] == "b" and first["parent_number"] == "2.2.3"
    assert call("related_sections", rrb=origin, element_id=first["element_id"])["status"] == "not_found"
    for key, rrb in [("source_evidence", origin), ("related_evidence", first["rrb"])]:
        evidence = call("get_evidence", evidence_id=first["shared"][0][key])
        assert evidence["verified"] and evidence["rrb"] == rrb
    for selector in ("element_id", "parent_id"):
        result = call("read_decision", rrb=first["rrb"], element_id=first[selector], include_children=True)
        assert any(r["element_id"] == first["element_id"] for r in result["sections"])
    nested = call("related_sections", rrb="2017/1251", number="3.3.5", limit=1)["results"][0]
    assert nested["rrb"] == "2024/260" and nested["section"] == "3.3"
    assert nested["parent_number"] == "3.3.9.2.1" and nested["parent_role"] == "Parteivorbringen"
    element = call("get_decision_outline", rrb=nested["rrb"], element_id=nested["element_id"])["elements"][0]
    assert element["parent_id"] == nested["parent_id"]
    print("OK graph selectors, limits, evidence and context")
