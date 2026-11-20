#!/usr/bin/env python3
"""Aggregate the final project benchmark suite into analysis-ready CSV files."""

import csv
import statistics
import sys
from collections import defaultdict
from pathlib import Path

WARMUP_DEFAULT = 1
IDENTITY = [
    "experiment", "records", "database", "workload", "operations", "threads",
    "bdb_type", "bdb_durability", "bdb_cache_size",
]
GROUP = [
    "experiment", "records", "database", "workload", "threads",
    "bdb_type", "bdb_durability",
]


def read_env(path: Path):
    data = {}
    for raw in path.read_text().splitlines():
        if not raw or raw.lstrip().startswith("#") or "=" not in raw:
            continue
        key, value = raw.split("=", 1)
        data[key.strip()] = value.strip()
    return data


def as_float(value):
    if value in (None, ""):
        return None
    try:
        return float(value)
    except ValueError:
        return None


def collect(root: Path, warmup_runs: int):
    rows = []
    metric_columns = None

    for env_path in sorted(root.rglob("case.env")):
        case_dir = env_path.parent
        if not (case_dir / ".complete").exists():
            continue
        meta = read_env(env_path)

        # Load is kept for reproducibility/runtime accounting but is not part of the
        # six repeated application executions.
        load_summary = case_dir / "load" / "summary.csv"
        if load_summary.exists():
            with load_summary.open(newline="") as handle:
                reader = csv.DictReader(handle)
                for source in reader:
                    if source.get("phase") != "load":
                        continue
                    if metric_columns is None:
                        metric_columns = [c for c in reader.fieldnames if c not in {"database", "workload", "phase"}]
                    rows.append({
                        **{k: meta.get(k, "") for k in IDENTITY},
                        "execution": "0",
                        "is_warmup": "",
                        "phase": "load",
                        **{k: source.get(k, "") for k in metric_columns},
                    })

        for run_dir in sorted(case_dir.glob("run_*")):
            summary = run_dir / "summary.csv"
            if not summary.exists():
                continue
            execution = int(run_dir.name.split("_", 1)[1])
            with summary.open(newline="") as handle:
                reader = csv.DictReader(handle)
                for source in reader:
                    if source.get("phase") != "run":
                        continue
                    if metric_columns is None:
                        metric_columns = [c for c in reader.fieldnames if c not in {"database", "workload", "phase"}]
                    rows.append({
                        **{k: meta.get(k, "") for k in IDENTITY},
                        "execution": str(execution),
                        "is_warmup": "1" if execution <= warmup_runs else "0",
                        "phase": "run",
                        **{k: source.get(k, "") for k in metric_columns},
                    })

    if not rows or metric_columns is None:
        raise SystemExit(f"No completed benchmark cases found below {root}")
    return rows, metric_columns


def write_rows(path: Path, rows, columns):
    with path.open("w", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=columns)
        writer.writeheader()
        writer.writerows(rows)


def aggregate(rows, metric_columns):
    groups = defaultdict(list)
    for row in rows:
        if row["phase"] != "run" or row["is_warmup"] == "1":
            continue
        key = tuple(row.get(c, "") for c in GROUP)
        groups[key].append(row)

    out = []
    for key in sorted(groups, key=lambda k: (k[0], int(k[1]), k[2], k[3], int(k[4]))):
        members = groups[key]
        result = dict(zip(GROUP, key))
        result["n"] = str(len(members))
        for metric in metric_columns:
            vals = [as_float(r.get(metric, "")) for r in members]
            vals = [v for v in vals if v is not None]
            result[f"{metric}_mean"] = f"{statistics.fmean(vals):.6f}" if vals else ""
            result[f"{metric}_stdev"] = (
                f"{statistics.stdev(vals):.6f}" if len(vals) > 1 else ("0.000000" if vals else "")
            )
        out.append(result)
    return out


def build_views(aggregate_rows):
    main = [r for r in aggregate_rows if r["experiment"] == "main_scaling"]

    # 10K workload comparison: A/C are supplemental; B comes from main_scaling.
    mix = [
        r for r in aggregate_rows
        if r["records"] == "10000" and (
            (r["experiment"] == "workload_mix" and r["workload"] in {"workloada", "workloadc"})
            or (r["experiment"] == "main_scaling" and r["workload"] == "workloadb")
        )
    ]

    # Durability view: contextual A results for all systems + BDB SYNC.
    durability = [
        r for r in aggregate_rows
        if r["records"] == "10000" and r["workload"] == "workloada" and (
            r["experiment"] == "workload_mix" or r["experiment"] == "bdb_sync"
        )
    ]
    return main, mix, durability


def main():
    if len(sys.argv) not in {2, 3}:
        raise SystemExit("usage: aggregate_project.py <suite_dir> [warmup_runs]")
    root = Path(sys.argv[1])
    warmup_runs = int(sys.argv[2]) if len(sys.argv) == 3 else WARMUP_DEFAULT

    rows, metric_columns = collect(root, warmup_runs)
    all_columns = IDENTITY + ["execution", "is_warmup", "phase"] + metric_columns
    write_rows(root / "all_runs.csv", rows, all_columns)

    agg = aggregate(rows, metric_columns)
    agg_columns = GROUP + ["n"]
    for metric in metric_columns:
        agg_columns += [f"{metric}_mean", f"{metric}_stdev"]
    write_rows(root / "aggregate.csv", agg, agg_columns)

    main_rows, mix_rows, durability_rows = build_views(agg)
    write_rows(root / "main_scaling.csv", main_rows, agg_columns)
    write_rows(root / "workload_mix.csv", mix_rows, agg_columns)
    write_rows(root / "durability.csv", durability_rows, agg_columns)

    print("\nAggregate RUN-phase throughput (warm-up excluded)")
    print(f"{'experiment':<14} {'records':>8} {'database':<11} {'workload':<10} {'n':>3} {'mean ops/s':>14}")
    for row in agg:
        print(
            f"{row['experiment']:<14} {row['records']:>8} {row['database']:<11} "
            f"{row['workload']:<10} {row['n']:>3} {row.get('throughput_ops_s_mean', ''):>14}"
        )

    print(f"\nWrote {root / 'all_runs.csv'}")
    print(f"Wrote {root / 'aggregate.csv'}")
    print(f"Wrote {root / 'main_scaling.csv'}")
    print(f"Wrote {root / 'workload_mix.csv'}")
    print(f"Wrote {root / 'durability.csv'}")


if __name__ == "__main__":
    main()
