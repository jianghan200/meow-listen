"""Offline reference vectors for the design. No Android runtime or real media is used."""
import csv
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


policy = json.loads(read("policy.json"))
cases = json.loads(read("cases.json"))
review = policy["review"]
count = 0


def verify(label, actual, expected):
    global count
    if actual != expected:
        raise ValueError(f"{label}: {actual!r} != {expected!r}")
    count += 1


def schedule(events):
    # Test vectors use a fixed local hour. Android must separately test UTC and DST.
    step = recovery = misses = 0
    due = last = None
    for day, outcome, _, _ in events:
        if outcome == "DEMO" and due is None:
            due = day + 1
        elif day != last and (due is None or day >= due) and outcome in ("HIT", "MISS", "HELP"):
            last = day
            if outcome == "HIT":
                step = min(len(review["intervalDays"]), step + 1)
                misses = 0
                gap = review["intervalDays"][step - 1]
                if recovery:
                    gap = min(gap, 3 if recovery == 2 else 7)
                    recovery -= 1
                due = day + gap
            elif outcome == "MISS":
                step = max(0, step - 1)
                misses += 1
                recovery = 2
                due = day + (review["cooldownDays"] if misses >= review["leechMissDays"] else 1)
            else:
                due = day + 1
        yield step, due


def reward(mode, n, attempted, hits, finished, settled):
    if settled or not finished or not attempted or mode not in ("MID", "END"):
        return 0
    if n == 1:
        return int(hits == 1)
    if attempted < n:
        return 1
    return 3 if hits == n else 2 if hits == n - 1 else 1


def caps(level, seconds):
    row = policy["levels"][level]
    limit = 1 if seconds < 45 else 2 if seconds < 120 else 5
    return [min(limit, row["newPerEpisode"]), row["midMax"] if seconds >= 120 else 0,
            min(limit, row["endMax"])]


def main():
    rows = list(csv.DictReader(read("pilot.tsv").splitlines(), delimiter="\t"))
    targets = {r["id"] for r in rows}
    verify("unique ids", (len(rows), len(targets)), (72, 72))
    verify("frames", sum(r["family"] == "frame" for r in rows), 12)
    for row in rows:
        verify(row["id"], all(row.values()) and None not in row and
               int(row["minL"]) in range(6) and row["utility"] in ("1", "2"), True)
    verify("levels", [r["id"] for r in policy["levels"]], [f"L{i}" for i in range(6)])
    verify("weight sum", sum(policy["scoreWeights"].values()), 100)
    weights = [policy["scoreWeights"][key] for key in cases["scoreFields"]]
    for name, vector, expected, allowed in cases["scores"]:
        verify(name + " dimensions", len(vector), len(weights))
        score = sum(w * x for w, x in zip(weights, vector)) / 2
        verify(name, (score, score >= policy["minScore"] and min(vector[0], vector[2]) > 0),
               (expected, allowed))
    for name, events in cases["reviewTraces"].items():
        for event, result in zip(events, schedule(events)):
            verify(name + str(event), result, tuple(event[2:]))
    for row in cases["stars"]:
        verify(str(row), reward(*row[:-1]), row[-1])
    for level, seconds, *expected in cases["lessonCaps"]:
        verify(f"L{level} {seconds}s", caps(level, seconds), expected)
    for values, expected in cases["answerSets"]:
        verify(str(values), 2 <= len(values) <= 4 and values.count("TRUE") == 1 and
               values.count("FALSE") == len(values) - 1, expected)
    cues = {}
    for block in read("sample.srt").strip().split("\n\n"):
        idx, timing, line = block.splitlines()
        h, m, s, ms = map(int, re.split("[:,]", timing.split(" --> ")[1]))
        cues[int(idx)] = (h * 3600 + m * 60 + s + ms / 1000, line)
    verify("cues", len(cues), 12)
    for cue in cases["cueTests"]:
        end, line = cues[cue["id"]]
        verify(cue["target"], (end, cue["span"] in line, cue["target"] in targets),
               (cue["minPlaybackSec"], True, True))
    item = json.loads(read("example-item.json"))
    ref = item["evidence"]
    cue = cues[int(ref["cueIds"][0])]
    verify("Q5 evidence", cue, (ref["endMs"] / 1000, ref["surface"]))
    verify("Q5 span", cue[1][slice(*ref["span"])], "in")
    verify("Q5 policy", item["version"]["policy"], policy["policyVersion"])
    valid = [o["id"] for o in item["options"]
             if ["ball.toy", item["key"]["targetId"], "box.container"] in o["facts"]]
    verify("Q5 answer", valid, [item["correctChoiceId"]])
    verify("Q5 exclusive alternatives", sorted(o["facts"][0][1] for o in item["options"]),
           sorted(item["exclusiveRelations"]))
    verify("Q5 status", item["status"], "SPEC_ONLY")
    for path in ROOT.glob("*.md"):
        for href in re.findall(r"\]\(([^)]+)\)", path.read_text(encoding="utf-8")):
            if "://" not in href and (not href.startswith("../") or (ROOT.parents[1] / "AGENTS.md").is_file()):
                verify(href, (ROOT / href).is_file(), True)
    print(f"{count} reference checks passed. {len(cases['androidOnly'])} Android scenarios remain untested.")


if __name__ == "__main__":
    main()
