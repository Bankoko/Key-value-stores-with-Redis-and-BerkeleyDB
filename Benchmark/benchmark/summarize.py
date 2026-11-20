#!/usr/bin/env python3
"""Summarize YCSB output files of one results directory into summary.csv."""
import csv
import re
import sys
from pathlib import Path

OPERATIONS = ["READ", "UPDATE", "INSERT", "SCAN"]
LINE = re.compile(r"^\[(\w+)\], ([^,]+), (.+)$")


def parse(path):
    metrics = {}
    for line in path.read_text().splitlines():
        match = LINE.match(line.strip())
        if match:
            metrics[(match.group(1), match.group(2).strip())] = match.group(3).strip()
    return metrics


def main(results_dir):
    results_dir = Path(results_dir)
    columns = ["database", "workload", "phase", "runtime_ms", "throughput_ops_s"]
    for op in OPERATIONS:
        prefix = op.lower()
        columns += [
            prefix + "_operations",
            prefix + "_avg_us",
            prefix + "_p50_us",
            prefix + "_p95_us",
            prefix + "_p99_us",
        ]

    rows = []
    for path in sorted(results_dir.glob("*_*_*.txt")):
        db, workload, phase = path.stem.split("_", 2)
        m = parse(path)
        row = {
            "database": db,
            "workload": workload,
            "phase": phase,
            "runtime_ms": m.get(("OVERALL", "RunTime(ms)"), ""),
            "throughput_ops_s": m.get(("OVERALL", "Throughput(ops/sec)"), ""),
        }
        for op in OPERATIONS:
            prefix = op.lower()
            row[prefix + "_operations"] = m.get((op, "Operations"), "")
            row[prefix + "_avg_us"] = m.get((op, "AverageLatency(us)"), "")
            row[prefix + "_p50_us"] = m.get((op, "50thPercentileLatency(us)"), "")
            row[prefix + "_p95_us"] = m.get((op, "95thPercentileLatency(us)"), "")
            row[prefix + "_p99_us"] = m.get((op, "99thPercentileLatency(us)"), "")
        rows.append(row)

    out = results_dir / "summary.csv"
    with out.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=columns)
        writer.writeheader()
        writer.writerows(rows)

    print()
    print("%-11s %-10s %-5s %14s %12s %12s %12s" %
          ("database", "workload", "phase", "throughput", "read avg us", "read p99 us", "upd avg us"))
    for r in rows:
        print("%-11s %-10s %-5s %14s %12s %12s %12s" % (
            r["database"], r["workload"], r["phase"], r["throughput_ops_s"],
            r["read_avg_us"], r["read_p99_us"], r["update_avg_us"]))
    print("\nSummary written to %s" % out)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: summarize.py <results_dir>")
    main(sys.argv[1])
