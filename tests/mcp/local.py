"""Read-only local installation check for RRB 2024/460 and BGS 711.1."""
import argparse
import json
import subprocess
from itertools import count
from pathlib import Path

from pilot import pilot_rows

server = Path(__file__).resolve().parents[2] / "mcp/build/install/mcp/bin/mcp"


def check(process, pilot, ger):
    ids = count(1)

    def request(method, **params):
        msg = dict(jsonrpc="2.0", method=method, params=params)
        if method != "notifications/initialized":
            msg["id"] = next(ids)
        print(json.dumps(msg), file=process.stdin, flush=True)
        if "id" in msg:
            response = json.loads(process.stdout.readline())
            assert response["id"] == msg["id"] and "result" in response, response
            return response["result"]

    def call(name, **args):
        result = request("tools/call", name=name, arguments=args)
        assert not result["isError"], result
        return result["structuredContent"]

    request("initialize", protocolVersion="2025-11-25", capabilities={},
            clientInfo={"name": "local-install", "version": "1"})
    request("notifications/initialized")
    tools = request("tools/list")["tools"]
    assert {"search_decisions", "search_bgs"} <= {tool["name"] for tool in tools}, "Check SOLEX_INDEX_DIR"

    if ger:
        from ger import check_ger
        check_ger(call)
    if pilot:
        rows = pilot_rows(lambda **args: call("decision_metadata", collection="RRB", **args))
        print(f"OK: {len(rows)} RRB match tests/rrb.txt")

    number = "2024/460"
    hit = call("search_decisions", rrb=number, query="Balsthal")["results"][0]
    assert hit["rrb"] == number
    original = call("read_decision", rrb=number, element_id=hit["matches"][0]["element_id"])
    assert any("balsthal" in s["original"].lower() for s in original["sections"])

    version = call("get_version", bgs="711.1", as_of=hit["date"])["version_id"]
    assert call("search_bgs", version_id=version, query="Nutzungspläne")["results"]
    refs = call("get_decision_references", rrb=number)["references"]
    ref, target = next((r, t) for r in refs for t in r["targets"]
                       if t.get("bgs") == "711.1" and t.get("version_id") == version and "element_id" in t)
    provision = call("read_provision", version_id=version, element_id=target["element_id"])
    assert provision["status"] == "ok" and provision["sections"]
    print(f"OK: {len(tools)} tools, RRB {number}, {ref['literal']} -> BGS 711.1 ({hit['date']})")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--pilot", action="store_true", help="Verify the exact set of 150 RRB")
    parser.add_argument("--ger", action="store_true", help="Check 79 GER alongside the 150 RRB")
    args = parser.parse_args()
    with subprocess.Popen([server], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as process:
        check(process, args.pilot, args.ger)
