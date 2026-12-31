"""Read-only pilot check. Run before withdrawal of 2023/1122, while absent and after restore."""
import json
import subprocess
import sys
from itertools import count
from pathlib import Path

server = Path(__file__).resolve().parents[2] / "mcp/build/install/mcp/bin/mcp"
ids = count(1)


def send(method, **params):
    message = dict(jsonrpc="2.0", method=method, params=params)
    if method != "notifications/initialized":
        message["id"] = next(ids)
    print(json.dumps(message), file=process.stdin, flush=True)
    if "id" in message:
        reply = json.loads(process.stdout.readline())
        assert reply["id"] == message["id"]
        return reply["result"]


def call(name, **arguments):
    reply = send("tools/call", name=name, arguments=arguments)
    assert not reply["isError"], reply
    return reply["structuredContent"]


def check(present):
    number = "2023/1122"
    catalog = call("decision_metadata")
    docs = call("get_decision_documents", rrb=number)
    local = call("search_decisions", rrb=number, query="Niedergösgen")
    search = call("search_decisions", query="Niedergösgen")
    incoming = call("find_decisions_by_decision", rrb=number)
    outgoing = call("find_decisions_by_decision", rrb="2022/1039")
    citations = [entry for entry in call("get_decision_references", rrb="2024/260")["references"]
                 if "2023/1122" in entry["literal"] and entry["kind"] == "Entscheid"]
    assert catalog["total"] == (150 if present else 149)
    assert bool(docs["documents"]) == bool(local["results"]) == present
    assert any(r["rrb"] == number for r in search["results"]) == present
    assert sum(len(r["matches"]) for r in incoming["results"] if r["rrb"] == "2024/260") == 2 * present
    assert sum(len(r["matches"]) for r in outgoing["results"] if r["rrb"] == number) == 2 * present
    assert len(citations) == 2
    for ref in citations:
        assert ref["status"] == ("Aufgeloest" if present else "KeinTreffer")
        if present:
            assert [t["rrb"] for t in ref["targets"]] == [number]
        else:
            assert ref["reason"] == "DECISION_NOT_FOUND" and not ref["targets"]
    print(json.dumps([catalog, docs, local, search, incoming, outgoing, citations], sort_keys=True))


if __name__ == "__main__":
    if sys.argv[1:] not in (["present"], ["absent"]):
        sys.exit("Expected present or absent")
    with subprocess.Popen([server], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as process:
        send("initialize", protocolVersion="2025-11-25", capabilities={},
             clientInfo={"name": "withdrawal", "version": "1"})
        send("notifications/initialized")
        check(sys.argv[1] == "present")
