#!/usr/bin/env python3
"""
Generate the candidate figures for the Redis / Berkeley DB / PostgreSQL YCSB report.

Expected input:
  - either one merged CSV containing the `experiment` column
  - or three files in ./results:
        main_scaling.csv
        workload_mix.csv
        durability.csv

Only measured RUN rows are used. Warm-up runs are excluded.
The script plots the mean of the retained repetitions and uses their
standard deviation as error bars.
"""

from __future__ import annotations

import argparse
from pathlib import Path
import sys

import matplotlib.pyplot as plt
import pandas as pd


DATABASE_ORDER = ["berkeleydb", "redis", "postgres"]
DATABASE_LABELS = {
    "berkeleydb": "Berkeley DB",
    "redis": "Redis",
    "postgres": "PostgreSQL",
}
WORKLOAD_ORDER = ["workloada", "workloadb", "workloadc"]
WORKLOAD_LABELS = {
    "workloada": "A (50% READ / 50% UPDATE)",
    "workloadb": "B (95% READ / 5% UPDATE)",
    "workloadc": "C (100% READ)",
}


def load_results(input_file: Path | None, results_dir: Path) -> pd.DataFrame:
    """Load either a merged CSV or the three experiment CSVs."""
    if input_file is not None:
        if not input_file.exists():
            raise FileNotFoundError(f"Input CSV not found: {input_file}")
        return pd.read_csv(input_file)

    merged = results_dir / "benchmark_results.csv"
    if merged.exists():
        return pd.read_csv(merged)

    filenames = [
        "main_scaling.csv",
        "workload_mix.csv",
        "durability.csv",
    ]
    frames = []
    for filename in filenames:
        path = results_dir / filename
        if path.exists():
            frames.append(pd.read_csv(path))

    if not frames:
        raise FileNotFoundError(
            "No input data found. Provide --input merged.csv, or place "
            "main_scaling.csv, workload_mix.csv and durability.csv "
            f"inside {results_dir}."
        )

    return pd.concat(frames, ignore_index=True)


def prepare_data(df: pd.DataFrame) -> pd.DataFrame:
    required = {
        "experiment", "records", "database", "workload", "phase",
        "is_warmup", "throughput_ops_s", "read_avg_us", "update_avg_us",
        "bdb_durability",
    }
    missing = required - set(df.columns)
    if missing:
        raise ValueError(
            "Missing columns in input CSV: " + ", ".join(sorted(missing))
        )

    data = df.copy()
    for column in [
        "records", "is_warmup", "throughput_ops_s",
        "read_avg_us", "update_avg_us",
    ]:
        data[column] = pd.to_numeric(data[column], errors="coerce")

    # Keep measured workload runs only; exclude the first warm-up run.
    data["phase"] = data["phase"].astype(str).str.lower()
    data = data[data["phase"] == "run"]
    data = data[data["is_warmup"].fillna(0) == 0]

    for column in ["experiment", "database", "workload", "bdb_durability"]:
        data[column] = data[column].fillna("").astype(str).str.lower()

    data["database"] = data["database"].str.strip()
    data["workload"] = data["workload"].str.strip()
    data["experiment"] = data["experiment"].str.strip()
    data["bdb_durability"] = data["bdb_durability"].str.strip()

    if data.empty:
        raise ValueError("No non-warm-up RUN rows found in the input CSV.")

    return data


def aggregate(data: pd.DataFrame, group_columns: list[str], metric: str):
    """Return mean, standard deviation and number of retained runs."""
    return (
        data.groupby(group_columns, dropna=False)[metric]
        .agg(mean="mean", std="std", n="count")
        .reset_index()
    )


def save_figure(fig, output_dir: Path, filename: str):
    output_dir.mkdir(parents=True, exist_ok=True)
    path = output_dir / filename
    fig.tight_layout()
    fig.savefig(path, bbox_inches="tight")
    print(f"Saved: {path}")
    plt.show()
    plt.close(fig)


def scaling_plot(data, metric, ylabel, title, filename, output_dir, log_y=False):
    subset = data[
        (data["experiment"] == "main_scaling")
        & (data["workload"] == "workloadb")
    ]
    stats = aggregate(subset, ["records", "database"], metric)

    fig, ax = plt.subplots(figsize=(8.5, 5.2))
    for db in DATABASE_ORDER:
        part = stats[stats["database"] == db].sort_values("records")
        if part.empty:
            continue
        ax.errorbar(
            part["records"],
            part["mean"],
            yerr=part["std"].fillna(0),
            marker="o",
            capsize=4,
            linewidth=1.8,
            label=DATABASE_LABELS[db],
        )

    ax.set_xscale("log")
    if log_y:
        ax.set_yscale("log")
    ax.set_xlabel("Dataset size (number of records)")
    ax.set_ylabel(ylabel)
    ax.set_title(title)
    ax.grid(True, which="both", alpha=0.3)
    ax.legend()
    save_figure(fig, output_dir, filename)


def workload_plot(data, metric, ylabel, title, filename, output_dir, log_y=False):
    # A and C are in workload_mix; B at 10K is taken from main_scaling.
    a_c = data[
        (data["experiment"] == "workload_mix")
        & (data["records"] == 10000)
        & (data["workload"].isin(["workloada", "workloadc"]))
    ]
    b = data[
        (data["experiment"] == "main_scaling")
        & (data["records"] == 10000)
        & (data["workload"] == "workloadb")
    ]
    subset = pd.concat([a_c, b], ignore_index=True)

    stats = aggregate(subset, ["workload", "database"], metric)
    available_workloads = [
        w for w in WORKLOAD_ORDER if w in stats["workload"].unique()
    ]

    fig, ax = plt.subplots(figsize=(9, 5.4))
    width = 0.24
    x = list(range(len(available_workloads)))

    for i, db in enumerate(DATABASE_ORDER):
        values = []
        errors = []
        for workload in available_workloads:
            row = stats[
                (stats["workload"] == workload)
                & (stats["database"] == db)
            ]
            if row.empty:
                values.append(float("nan"))
                errors.append(0)
            else:
                values.append(float(row.iloc[0]["mean"]))
                errors.append(
                    0 if pd.isna(row.iloc[0]["std"])
                    else float(row.iloc[0]["std"])
                )
        positions = [v + (i - 1) * width for v in x]
        ax.bar(
            positions,
            values,
            width,
            yerr=errors,
            capsize=3,
            label=DATABASE_LABELS[db],
        )

    ax.set_xticks(x)
    ax.set_xticklabels([WORKLOAD_LABELS[w] for w in available_workloads])
    ax.set_ylabel(ylabel)
    ax.set_title(title)
    if log_y:
        ax.set_yscale("log")
    ax.grid(True, axis="y", alpha=0.3)
    ax.legend()
    save_figure(fig, output_dir, filename)


def durability_plot(data, metric, ylabel, title, filename, output_dir, log_y=False):
    # WRITE_NO_SYNC comes from the Workload A experiment; SYNC from bdb_sync.
    no_sync = data[
        (data["database"] == "berkeleydb")
        & (data["workload"] == "workloada")
        & (data["records"] == 10000)
        & (data["bdb_durability"] == "write_no_sync")
    ]
    sync = data[
        (data["experiment"] == "bdb_sync")
        & (data["database"] == "berkeleydb")
        & (data["workload"] == "workloada")
        & (data["records"] == 10000)
        & (data["bdb_durability"] == "sync")
    ]
    subset = pd.concat([no_sync, sync], ignore_index=True)
    subset = subset.copy()
    subset["configuration"] = subset["bdb_durability"].map({
        "write_no_sync": "WRITE_NO_SYNC",
        "sync": "SYNC",
    })

    stats = aggregate(subset, ["configuration"], metric)
    order = ["WRITE_NO_SYNC", "SYNC"]
    stats["configuration"] = pd.Categorical(
        stats["configuration"], categories=order, ordered=True
    )
    stats = stats.sort_values("configuration")

    fig, ax = plt.subplots(figsize=(7.2, 5))
    ax.bar(
        stats["configuration"].astype(str),
        stats["mean"],
        yerr=stats["std"].fillna(0),
        capsize=4,
    )
    ax.set_ylabel(ylabel)
    ax.set_title(title)
    if log_y:
        ax.set_yscale("log")
    ax.grid(True, axis="y", alpha=0.3)
    save_figure(fig, output_dir, filename)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--input",
        type=Path,
        default=Path("../published_results/final/all_runs.csv"),
        help="Path to the raw benchmark results.",
    )
    parser.add_argument(
        "--results-dir",
        type=Path,
        default=Path("../published_results/final"),
        help="Directory containing the experiment CSV files.",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path("../plots"),
        help="Directory where PDF figures are saved (default: ./plots).",
    )
    args = parser.parse_args()

    raw = load_results(args.input, args.results_dir)
    data = prepare_data(raw)

    print(f"Loaded {len(raw)} rows; retained {len(data)} non-warm-up RUN rows.")
    print("Generating candidate figures...")

    # Part 2 — Dataset scalability (Workload B, four dataset sizes).
    scaling_plot(
        data, "throughput_ops_s", "Throughput (operations/s)",
        "Dataset scalability — Workload B",
        "02_scalability_throughput.pdf", args.output_dir, log_y=True,
    )
    scaling_plot(
        data, "read_avg_us", "Mean READ latency (µs)",
        "READ latency vs dataset size — Workload B",
        "02_scalability_read_latency.pdf", args.output_dir,
    )
    scaling_plot(
        data, "update_avg_us", "Mean UPDATE latency (µs)",
        "UPDATE latency vs dataset size — Workload B",
        "02_scalability_update_latency.pdf", args.output_dir,
    )

    # Part 3 — Workload characteristics (A, B and C at 10K records).
    workload_plot(
        data, "throughput_ops_s", "Throughput (operations/s)",
        "Throughput by workload — 10K records",
        "03_workloads_throughput.pdf", args.output_dir, log_y=True,
    )
    workload_plot(
        data, "read_avg_us", "Mean READ latency (µs)",
        "READ latency by workload — 10K records",
        "03_workloads_read_latency.pdf", args.output_dir,
    )
    workload_plot(
        data, "update_avg_us", "Mean UPDATE latency (µs)",
        "UPDATE latency by workload — 10K records",
        "03_workloads_update_latency.pdf", args.output_dir,
    )

    # Part 4 — Berkeley DB durability (Workload A, 10K records).
    durability_plot(
        data, "throughput_ops_s", "Throughput (operations/s)",
        "Berkeley DB durability — Workload A, 10K records",
        "04_durability_throughput.pdf", args.output_dir, log_y=True,
    )
    durability_plot(
        data, "update_avg_us", "Mean UPDATE latency (µs)",
        "UPDATE latency by durability configuration — Workload A",
        "04_durability_update_latency.pdf", args.output_dir, log_y=True,
    )

    print(f"\nDone. Candidate PDF figures are in: {args.output_dir.resolve()}")


if __name__ == "__main__":
    main()
