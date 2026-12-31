"""Scoped RRB search on the full pilot, including section UUIDs and ambiguous numbers."""
from collections import Counter


def check_scoped(call, decisions):
    query = "Regierungsrat Beschluss Beschlüsse Beschwerde Genehmigung Verfügung Kanton Solothurn"
    for rrb in decisions:
        doc, = call("search_decisions", rrb=rrb, query=query)["results"]
        assert doc["rrb"] == rrb and doc["total_matches"] >= 1
        nodes = call("get_decision_outline", rrb=rrb)["elements"]
        by_id = {node["element_id"]: node for node in nodes}
        counts = Counter(node.get("number") for node in nodes)
        ids = {m["element_id"] for m in doc["matches"]}
        assert len(ids) == len(doc["matches"]) == min(doc["total_matches"], 10)
        assert ids <= by_id.keys()
        # Pick a uniquely numbered ancestor of a hit when possible.
        roots = [n for n in nodes if n.get("number") and counts[n["number"]] == 1]
        def under(node, root):
            while node["element_id"] != root["element_id"]:
                if "parent_id" not in node:
                    return False
                node = by_id[node["parent_id"]]
            return True

        root = max(roots, key=lambda r: sum(under(by_id[uid], r) for uid in ids))
        result = call("search_decisions", rrb=rrb, query=query, number=root["number"])
        assert result["status"] == "ok"
        assert result == call("search_decisions", rrb=rrb, query=query, element_id=root["element_id"])
        for hit in result["results"]:
            assert hit["rrb"] == rrb and hit["total_matches"] <= doc["total_matches"]
            assert all(under(by_id[m["element_id"]], root) for m in hit["matches"])

    def local(rrb="2024/260", **args):
        return call("search_decisions", rrb=rrb, query="rechtliches Gehör", **args)

    doc, = local()["results"]
    assert doc["total_matches"] == 77
    assert [m["number"] for m in doc["matches"][:4]] == ["3.3.11.2.3", "3.3.9.2.2", "3.3.12.2.3", "3.3.9.1.3"]
    branch, = local(number="3.3.11.2")["results"]
    assert [m["number"] for m in branch["matches"]] == ["3.3.11.2.3", "3.3.11.2.2", "3.3.11.2.1", "3.3.11.2"]
    first, = local(number="3.3.11.2", limit=1)["results"]
    assert first["total_matches"] == 4 and first["matches"] == branch["matches"][:1]
    assert first["matches"][0]["role"] == "Wuerdigung"
    assert local("2024/460", element_id=first["matches"][0]["element_id"])["status"] == "not_found"
    assert local("2022/1248", number="b")["status"] == "ambiguous_element"
    assert local("2024/99999")["status"] == "not_found"
    assert local("2024/1412", number="2.5")["status"] == "not_found"
    assert call("search_decisions", rrb="2024/260", query="und oder") == {"status": "ok", "results": []}
    print("OK scoped ranking and both subtree selectors in", len(decisions), "RRB")
