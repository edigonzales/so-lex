"""Run against the SO-LEX pilot with the same environment as the stdio server."""
import json
from itertools import count as sequence
import subprocess
from pathlib import Path

from incoming import check_incoming
from scoped import check_scoped
from decisions import check_decisions
from pilot import pilot_rows
from related import check_related

server = Path(__file__).resolve().parents[2] / "mcp/build/install/mcp/bin/mcp"
questions = [
    "Wann kann der Regierungsrat auf die Durchführung eines Augenscheins verzichten?",
    "Wann muss die Grundeigentümerschaft eine Mehrwertabgabe bezahlen?",
    "Wie behandelt der Regierungsrat eine Aufsichtsbeschwerde im Sinne einer Petition?",
    "Unter welchen Voraussetzungen kann der gesetzliche Waldabstand unterschritten werden?",
    "Wann liegt eine Verletzung des rechtlichen Gehörs vor?",
    "Wer ist durch einen Entscheid besonders betroffen und zur Beschwerde legitimiert?",
    "Für wie viele Jahre kann eine Planungszone erlassen werden?",
]


def send(method, request_id=None, **params):
    message = dict(jsonrpc="2.0", method=method, params=params)
    if request_id is not None:
        message["id"] = request_id
    print(json.dumps(message), file=process.stdin, flush=True)
    if request_id is not None:
        response = json.loads(process.stdout.readline())
        assert response["id"] == request_id
        return response


def call(request_id, name, **args):
    reply = send("tools/call", request_id, name=name, arguments=args)["result"]
    assert not reply["isError"]
    assert json.loads(reply["content"][0]["text"]) == reply["structuredContent"]
    return reply["structuredContent"]


def search(request_id, **args):
    return call(request_id, "search_decisions", **args)["results"]


ids = sequence(100)


def outline(rrb, **args):
    return call(next(ids), "get_decision_outline", rrb=rrb, **args)


def read(rrb, **args):
    return call(next(ids), "read_decision", rrb=rrb, **args)


def references(rrb, **args):
    return call(next(ids), "get_decision_references", rrb=rrb, **args)


def provision(version, **args):
    return call(next(ids), "read_provision", version_id=version, **args)


def bgs(name, **args):
    return call(next(ids), name, **args)


def check_catalog():
    def metadata(**args):
        return call(next(ids), "decision_metadata", **args)

    rows = pilot_rows(metadata)
    assert rows == sorted(sorted(rows, key=lambda r: r["rrb"]), key=lambda r: r["date"], reverse=True)
    assert metadata(title="Ortsplanung", page=5) == dict(status="ok", page=5, total=32, results=[])
    assert len(metadata(title="Ortsplanung", page=4)["results"]) == 2
    assert metadata(title="Balsth %") == dict(status="ok", page=1, total=0, results=[])
    match, = metadata(title="planung BALSTH", department="bjd",
                      from_date="2024-03-26", to_date="2024-03-26")["results"]
    assert match["rrb"] == "2024/460"
    assert metadata(rrb="2024/460")["results"] == [match]
    assert metadata(department="BJD") == metadata(department=match["department"])
    docs = []
    for row in rows:
        result = call(next(ids), "get_decision_documents", rrb=row["rrb"])
        assert result["status"] == "ok" and result["rrb"] == row["rrb"]
        main, *others = result["documents"]
        assert main["role"] == "Haupttext" and main["source_url"] == row["source_url"]
        assert main["has_text"] == row["has_text"] is True
        assert all(d["has_text"] is False for d in others)
        if row["rrb"] == "2021/1040":
            assert main["page_notes"] == [{"page": 20, "kind": "WenigText"}]
        if row["rrb"] == "2017/1940":
            assert [d["role"] for d in others] == ["Einzelanhang", "Metadaten", "Sonstiges"]
        docs.extend(result["documents"])
    assert len(docs) == len({d["document_id"] for d in docs}) == 309
    assert all(len(d["source_sha256"]) == 64 and isinstance(d["page_notes"], list) for d in docs)
    missing = call(next(ids), "get_decision_documents", rrb="2024/99999")
    assert missing["status"] == "not_found" and missing["documents"] == []
    for args in [{"page": 0}, {"page": 1.5}, {"title": " "}, {"from_date": "2021-02-29"},
                 {"to_date": "2022-01-01", "from_date": "2022-01-02"}, {"extra": 1}]:
        reply = send("tools/call", next(ids), name="decision_metadata", arguments=args)
        assert "error" in reply or reply["result"]["isError"]
    print("OK 150 RRB, 309 documents, metadata filters and pagination")
    return [row["rrb"] for row in rows]


def check_bgs():
    for term, number, origin in [("PAG", "711.18", "Kurzbezeichnung"),
                                 ("Planungsausgleichsgesetz", "711.18", "Kurzbezeichnung"),
                                 ("VWW", "931.72", "Register"), ("BGS 711.18", "711.18", "BGS")]:
        law, = bgs("find_law", query=term)["results"]
        assert law["bgs"] == number and law["matched_by"] == origin
    assert len(bgs("find_law", query="IVöB")["results"]) == 2
    assert not bgs("find_law", query="Unbekannter Erlass")["results"]
    new, old = bgs("get_version", bgs="711.18", list_all=True)["versions"]
    assert old["valid_until_exclusive"] == new["valid_from"] == "2027-01-01"
    for day, edition in [("2026-12-31", old), ("2027-01-01", new)]:
        uid = edition["version_id"]
        assert bgs("get_version", bgs="711.18", as_of=day)["version_id"] == uid
        assert bgs("get_version", bgs="711.18", version=edition["version"])["version_id"] == uid
        matches = bgs("search_bgs", query="Fälligkeit", version_id=uid)["results"]
        assert matches and all(hit["version_id"] == uid for hit in matches)
    assert bgs("get_version", bgs="711.18", as_of="1900-01-01")["status"] == "no_version"
    uid = old["version_id"]
    elements = bgs("get_bgs_outline", version_id=uid)["elements"]
    due, = [e for e in elements if e.get("heading") == "Fälligkeit"]
    branch = bgs("get_bgs_outline", version_id=uid, element_id=due["parent_id"])["elements"]
    assert branch[0]["heading"] == "Ausgleichsabgabe" and due in branch
    assert bgs("get_bgs_outline", version_id=new["version_id"], element_id=due["element_id"])["status"] == "no_element"
    hit, = bgs("search_bgs", query="Ausgleichsabgabe fällig", as_of="2021-03-16", limit=1)["results"]
    assert hit["element_id"] == due["element_id"] and hit["number"] == "10"
    assert bgs("search_bgs", query="und oder", version_id=uid)["results"] == []
    for name, args in [
            ("find_law", {"query": " "}),
            ("get_version", {"bgs": "711.18", "list_all": True, "as_of": "2020-01-01"}),
            ("get_version", {"bgs": "711.18", "as_of": "2020-02-31"}),
            ("get_bgs_outline", {"version_id": "invalid"}),
            ("search_bgs", {"query": "Wald", "limit": 11}),
            ("search_bgs", {"query": "Wald", "as_of": "2020-01-01", "version_id": uid})]:
        reply = send("tools/call", next(ids), name=name, arguments=args)
        assert "error" in reply or reply["result"]["isError"]
    for question in questions:
        hits = bgs("search_bgs", query=question, as_of="2026-12-29")["results"]
        assert len(hits) == len({hit["element_id"] for hit in hits}) == 10
        for hit in hits:
            assert 0 < len(hit["excerpt"]) <= 240
            text = provision(hit["version_id"], element_id=hit["element_id"])
            assert text["status"] == "ok" and text["bgs"] == hit["bgs"]
            assert text["requested_id"] == hit["element_id"]
            assert any(part.get("original") for part in text["sections"])
            if hit["kind"] == "Dokument":
                assert text["text_only"] and hit["page_from"] > 0
    print("OK BGS lookup, versions, outline, search and 70 original readings")


def check_legal_lookup():
    # The chosen passages are not always the first excerpt of the first RRB.
    cases = [
        ("2024/260", "3.3.11.2.3", 0, []),
        ("2021/358", "2.5", 3, [("711.18", "16"), ("711.18", "5")]),
        ("2016/1254", "2.1.3", 2, [("111.1", "26")]),
        ("2018/440", "4.1.4", 2, [("931.72", "5", "1", "c")]),
        ("2022/1248", "aab4e3a8-b031-31ea-9dfb-97082a329b40", 12, [("131.1", "31", "1"), ("131.1", "29")]),
        ("2023/1962", "2.1.1", 4, [("711.1", "23", "3"), ("124.11", "12", "1")]),
        ("2024/884", "2.2.1.1", 12, [("711.1", "23", "1"), ("711.1", "23", "4")]),
    ]
    assert len(questions) == len(cases)
    for question, (rrb, selector, total, addresses) in zip(questions, cases):
        assert search(next(ids), query=question, limit=1)[0]["rrb"] == rrb
        element = selector if "-" in selector else outline(rrb, number=selector)["elements"][0]["element_id"]
        result = references(rrb, element_id=element)
        assert result["status"] == "ok" and len(result["references"]) == total
        targets = []
        for ref in result["references"]:
            assert ref["element_id"] == element and ref["literal"] and ref["evidence_id"]
            if ref["status"] in ("Offen", "KeinTreffer", "Mehrdeutig"):
                assert ref["reason"] and not ref["targets"]
            targets.extend(t for t in ref["targets"] if t.get("bgs") and t.get("element_id"))
        assert len(targets) == len(addresses)
        for target, (law, number, *parts) in zip(targets, addresses):
            assert target["bgs"] == law
            version, node = target["version_id"], target["element_id"]
            address = dict(kind="Artikel" if law == "111.1" else "Paragraph", number=number)
            address.update(zip(("paragraph", "letter"), parts))
            direct = provision(version, element_id=node, full_context=True)
            assert direct == provision(version, **address, full_context=True)
            assert direct["status"] == "ok" and direct["requested_id"] == node
            assert direct["version_id"] == version and direct["bgs"] == law
            assert any(s["in_selection"] and s.get("original") for s in direct["sections"])
            if law == "931.72":
                exact = provision(version, element_id=node)
                assert exact["sections"] == [s for s in direct["sections"] if s["in_selection"]]
                assert len(exact["sections"]) == 1 < len(direct["sections"])
                assert "ausserhalb der Bauzone" in exact["sections"][0]["original"]
    version = "b3dcc2ff-8479-384b-afb3-68fdda5d014a"
    node = "abfcd436-11cb-341f-8515-2ece58021f8c"
    element = "01d4c647-e6e9-3697-bd15-23aebe4f5e26"
    assert provision("dc9a1f68-e580-3f3a-9c84-b3e44a7a7416", element_id=node)["status"] == "no_element"
    assert provision(node, element_id=node)["status"] == "no_version"
    assert provision(version, kind="Paragraph", number="999999")["status"] == "no_element"
    assert references("2018/440", element_id=element)["status"] == "not_found"
    assert len(references("2024/460")["references"]) == 543
    parent = outline("2018/440", number="4.1")["elements"][0]["element_id"]
    branch = references("2018/440", element_id=parent, include_children=True)
    assert any(ref["section"] == "4.1.4" for ref in branch["references"])
    for args in [{}, {"element_id": "bad"}, {"element_id": node, "number": "5"},
                 {"kind": "Paragraph"}, {"kind": "Article", "number": "1"},
                 {"element_id": node, "full_context": "true"}]:
        reply = send("tools/call", next(ids), name="read_provision", arguments=dict(version_id=version, **args))
        assert "error" in reply or reply["result"]["isError"]


def check_navigation():
    for tool in (outline, read):
        assert tool("2022/1248", number="b")["status"] == "ambiguous_element"
        assert tool("2024/260", number="missing")["status"] == "not_found"
        assert tool("2024/260", element_id="1f453e6e-40da-3a56-b1cb-a5d771aef5cd")["status"] == "not_found"
    for name, args in [("read_decision", {}), ("read_decision", {"number": "1", "include_children": "true"}),
                       ("get_decision_outline", {"element_id": "bad"}),
                       ("get_decision_outline", {"include_children": True}),
                       ("read_decision", {"number": "1", "element_id": "1f453e6e-40da-3a56-b1cb-a5d771aef5cd"})]:
        reply = send("tools/call", next(ids), name=name, arguments=dict(rrb="2024/260", **args))
        assert "error" in reply or reply["result"]["isError"]
    assert read("2022/1248", element_id="1f453e6e-40da-3a56-b1cb-a5d771aef5cd")["sections"][0]["heading"] == "Beurteilung durch den Regierungsrat"
    root, *rest = outline("2024/260")["elements"]
    assert len(rest) == 478 and "parent_id" not in root
    assert read("2024/260", element_id=root["element_id"])["status"] == "no_text"
    branch = outline("2024/260", number="3.3.8.1")["elements"]
    assert [e["has_children"] for e in branch] == [True, False, False]
    sections = read("2024/260", number="3.3.8.1", include_children=True)["sections"]
    assert [e["element_id"] for e in branch] == [s["element_id"] for s in sections]
    assert [s.get("role") for s in sections] == [None, "Parteivorbringen", "Wuerdigung"]
    assert "Die Beschwerde ist diesbezüglich abzuweisen." in sections[-1]["original"]
    assert len(read("2024/260", number="3.3.8.1")["sections"]) == 1
    assert len(read("2024/460", number="3.2", include_children=True)["sections"]) == 38


with subprocess.Popen([server], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as process:
    send("initialize", 1, protocolVersion="2025-11-25", capabilities={},
         clientInfo={"name": "pilot", "version": "1"})
    send("notifications/initialized")
    tools = send("tools/list", 2)["result"]["tools"]
    assert {"decision_metadata", "get_decision_documents"} <= {t["name"] for t in tools}
    assert {"get_evidence", "find_decisions_by_decision", "find_decisions_by_provision"} <= {t["name"] for t in tools}
    assert {"search_decisions", "get_decision_outline", "read_decision", "get_decision_references", "read_provision"} <= {t["name"] for t in tools}
    assert {"find_law", "get_version", "get_bgs_outline", "search_bgs"} <= {t["name"] for t in tools}
    first = search(3, query=questions[0], limit=1)
    assert first[0]["rrb"] == "2024/260"
    assert any(h.get("number") == "3.3.11.2.3" and h["page_from"] == 106
               and "verzichtet werden" in h["excerpt"] for h in first[0]["matches"])
    assert search(4, query="und oder") == []
    for i, invalid in enumerate([{}, {"query": " "}, {"query": "test", "limit": 11},
                                 {"query": "test", "limit": 0}, {"query": "test", "extra": True}], 5):
        reply = send("tools/call", i, name="search_decisions", arguments=invalid)
        assert "error" in reply or reply["result"]["isError"]
    assert {"related_decisions", "related_sections"} <= {t["name"] for t in tools}
    def lookup(tool, **args):
        return call(next(ids), tool, **args)

    check_decisions(lookup)
    check_related(lookup)
    decisions = check_catalog()
    check_scoped(lookup, decisions)
    check_incoming(lookup, decisions)
    uid = "00000000-0000-0000-0000-000000000000"
    for name, cases in {
        "search_decisions": [{"query": "Gehör", "number": "3"}, {"query": "Gehör", "rrb": " "},
                       {"query": "Gehör", "rrb": "2024/260", "element_id": "bad"},
                       {"query": "Gehör", "rrb": "2024/260", "number": "3", "element_id": uid}],
        "related_decisions": [{"rrb": "2024/460", "limit": n} for n in (0, 11, 1.5)] +
                       [{"rrb": "2024/460", "include_evidence": 1}, {"rrb": "2024/460", "number": "1"}],
        "related_sections": [{"rrb": "2024/460"}, {"rrb": "2024/460", "element_id": "bad"},
                             {"rrb": "2024/460", "element_id": uid, "number": "1"}],
        "find_decisions_by_provision": [{}, {"bgs": "711.1", "kind": "Paragraph"}, {"bgs": "711.1", "paragraph": "4"},
                                  {"bgs": "711.1", "element_id": uid, "version_id": uid}, {"version_id": uid},
                                  {"bgs": "711.1", "kind": "Section", "number": "23"}],
        "find_decisions_by_decision": [{"rrb": " "}, {"rrb": "2024/460", "page": 0}, {"rrb": "2024/460", "page": 1.5},
                                 {"rrb": "2024/460", "court": "Bundesgericht"}, {"consideration": "1"},
                                 {"decision_number": "1C_180/2022"}, {"rrb": "2024/460", "consideration": ""},
                                 {"collection": "BGE", "volume": 106, "division": "Ia", "page_number": 0},
                                 {"collection": "BGE", "year": 2022, "number": "1"},
                                 {"collection": "SOG", "year": 2022.5, "number": "1"},
                                 {"collection": "SOG", "year": 2022, "number": "1", "page_number": 5}],
        "get_evidence": [{"evidence_id": "bad"}, {"evidence_id": uid, "context": -1}, {"evidence_id": uid, "other": 1}]
    }.items():
        for args in cases:
            reply = send("tools/call", next(ids), name=name, arguments=args)
            assert "error" in reply or reply["result"]["isError"]
    check_bgs()
    check_navigation()
    check_legal_lookup()
    count = 0
    for i, question in enumerate(questions, 10):
        decisions = search(i, query=question)
        if i == 10:
            assert decisions[:1] == first
        assert len(decisions) == len({d["rrb"] for d in decisions}) == 10
        for decision in decisions:
            hits = decision["matches"]
            assert 1 <= len(hits) == len({h["element_id"] for h in hits}) <= 3
            for h in hits:
                assert 0 < len(h["excerpt"]) <= 240
                assert h.get("page_to", h["page_from"]) >= h["page_from"] > 0
                rrb = decision["rrb"]
                branch = outline(rrb, element_id=h.get("parent_id", h["element_id"]))["elements"]
                node, = [n for n in branch if n["element_id"] == h["element_id"]]
                assert all(node.get(k) == h.get(k) for k in ("parent_id", "number", "heading", "role"))
                if "parent_id" in h:
                    assert branch[0]["element_id"] == h["parent_id"]
                    assert branch[0]["has_children"] and branch[0].get("number") == h.get("parent_number")
                result = read(rrb, element_id=h["element_id"])
                assert result["status"] == "ok" and result["rrb"] == rrb
                assert len(result["source_sha256"]) == 64 and result["source_url"]
                for part in result["sections"]:
                    assert part["element_id"] == h["element_id"] and part["original"] and part["text_id"]
                assert node["page_from"] <= h["page_from"] <= h.get("page_to", h["page_from"]) <= node["page_to"]
                count += 1
    assert count == 209
    print("OK 7 questions, 70 decision slots, 209 excerpts with outline and original")
