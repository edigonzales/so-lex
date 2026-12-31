"""Public GER and RRB in the same database, tested through stdio only."""
import csv
from pathlib import Path


def check_ger(call):
    with (Path(__file__).resolve().parents[2] / "gretl/ger.tsv").open() as source:
        catalogue = {r["publication"]: r for r in csv.DictReader(source, delimiter="\t", quoting=csv.QUOTE_NONE)}
    assert len(catalogue) == 79
    assert call("decision_metadata")["total"] == 229
    assert call("decision_metadata", collection="GER", decision_type="RRB")["total"] == 25
    assert call("decision_metadata", collection="GER", authority="Anwaltskammer")["total"] == 5
    rows = [row for page in range(1, 9)
            for row in call("decision_metadata", collection="GER", page=page)["results"]]
    assert len(rows) == len({row["decision_id"] for row in rows}) == len(catalogue)
    leads = references = verified = 0
    for row in rows:
        assert "rrb" not in row and row["collection"] == "GER"
        publication = f'{row["publication_number"]}/{row["publication_year"]}'
        entry = catalogue.pop(publication)
        assert row["title"] == entry["title"] and row["date"] == (entry["date"] or None)
        assert row["decision_type"] == entry["type"] and row["authority"] == entry["authority"]
        identity = {"decision_id": row["decision_id"]}
        selector = {key: row[key] for key in ("collection", "publication_year", "publication_number")}
        assert call("decision_metadata", **selector)["results"] == [row]
        source = call("get_decision_documents", **identity)["documents"]
        assert len(source) == 1 and source[0]["source_url"] == entry["url"] and source[0]["has_text"]
        outline = call("get_decision_outline", **selector)
        assert outline["decision_id"] == row["decision_id"]
        lead = [g for g in outline["elements"] if g.get("role") == "Leitsatz"]
        assert len(lead) <= 1
        if lead:
            parts = call("read_decision", **identity, element_id=lead[0]["element_id"])["sections"]
            assert parts and all(p["role"] == "Leitsatz" and p["original"] for p in parts)
            leads += len(parts)
        refs = call("get_decision_references", **identity)["references"]
        references += len(refs)
        if refs:
            evidence = call("get_evidence", evidence_id=refs[0]["evidence_id"])
            assert evidence["verified"] and evidence["decision_id"] == row["decision_id"]
            verified += 1
    assert not catalogue and leads == 189 and verified == 79
    key = dict(collection="GER", publication_number="4", publication_year=2014)
    ger = call("decision_metadata", **key)["results"][0]
    original = call("decision_metadata", rrb="2014/345")["results"][0]
    assert ger["decision_number"] == original["rrb"] and ger["decision_id"] != original["decision_id"]
    assert ger["source_url"] != original["source_url"]
    link = dict(decision_id=original["decision_id"], rrb="2014/345", method="RRB_NUMBER_DATE_AUTHORITY")
    publications = [dict(key, decision_id=ger["decision_id"])]
    assert ger["original_decision"] == link and original["publications"] == publications
    assert [r for r in rows if "original_decision" in r] == [ger]
    assert call("get_decision_outline", **key)["original_decision"] == link
    assert call("get_decision_documents", rrb="2014/345")["publications"] == publications
    assert call("read_decision", decision_id=ger["decision_id"], number="2.3.2.1")["original_decision"] == link
    both = call("find_decisions_by_provision", version_id="9d0600cd-a0a7-37ee-b739-fc2182dff598",
                element_id="5d4c7155-69ab-3dc9-90b4-1058788b8ff6")["results"]
    indexed = {r["decision_id"]: r for r in both}
    assert indexed[ger["decision_id"]]["original_decision"] == link
    assert indexed[original["decision_id"]]["publications"] == publications
    hits = call("search_decisions", query="Mitwirkungspflicht", collection="GER")["results"]
    assert hits and all(h["collection"] == "GER" for h in hits)
    scoped = call("search_decisions", query="Mitwirkungspflicht", **key)["results"][0]
    assert scoped["decision_id"] == ger["decision_id"] and scoped["original_decision"] == link
    assert call("find_decisions_by_provision", bgs="711.1", collection="GER")["total"] > 0
    assert call("find_decisions_by_decision", rrb="2014/345", source_collection="GER")["total"] == 0
    cited = dict(collection="GER", publication_number="2", publication_year=2009)
    incoming = call("find_decisions_by_decision", **cited)
    assert any(r.get("publication_year") == 2015 for r in incoming["results"])
    published = next(r for r in incoming["results"] if r.get("publication_year") == 2015)
    assert call("find_decisions_by_decision", rrb="2009/2285")["total"] == 0
    ref = next(r for r in call("get_decision_references", decision_id=published["decision_id"])
               ["references"] if r["literal"] == "GER 2/2009")
    target = ref["targets"][0]
    assert target["decision_id"] == call("decision_metadata", **cited)["results"][0]["decision_id"]
    assert call("find_decisions_by_decision", decision_id=target["decision_id"]) == incoming
    # The same RRB mentions the GER publication and the unavailable original.
    assert any(r.get("rrb") == "2024/348" for r in incoming["results"])
    assert call("decision_metadata", collection="RRB")["total"] == 150
    for number, year in [(2, 2007), (3, 2006), (17, 1994), (24, 1993), (3, 2015),
                         (2, 2009), (4, 2006), (2, 2013)]:
        publication = dict(collection="GER", publication_year=year, publication_number=str(number))
        uid = call("decision_metadata", **publication)["results"][0]["decision_id"]
        result = call("find_decisions_by_decision", decision_id=uid)
        for origin in result["results"]:
            refs = call("get_decision_references", decision_id=origin["decision_id"])["references"]
            for match in origin["matches"]:
                assert any(r["reference_id"] == match["reference_id"] and
                           any(t["decision_id"] == uid and t["target_id"] == match["target_id"]
                               for t in r["targets"]) for r in refs)

    assert call("search_decisions", query="Bau", authority="Anwaltskammer", collection="RRB")["results"] == []
    assert call("related_sections", rrb="2024/460", number="3.2.2.3", source_collection="GER")["status"] == "ok"
    assert call("related_decisions", **key)["status"] == "ok"
    print(f"GER OK, 79 publications, {leads} lead paragraphs, {references} citations, {verified} evidence samples")
