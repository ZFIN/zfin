# Comparing two databases table by table

Use this to see what a change did to the data: snapshot the database on a stack
without the change and on one with it, after running the same load or job on
both, then compare the two snapshots. It covers every table, so it also shows
side effects on tables the change was not meant to touch.

The scripts are in `server_apps/DB_maintenance/postgres/`:

| Script | What it does |
|---|---|
| `snapshot_table_summary.sh` | One CSV row per table: row count, a hash of its contents, and a "real" hash that leaves out surrogate IDs and timestamps. With `HASHDIR`, also the sorted per-row hashes, for exact row counts in the comparison. |
| `compare_table_summaries.sh` | Joins two snapshots into a per-table report and prints a summary. |
| `churn_columns.sh` | Decides which columns the real hash leaves out (used by the snapshot). |
| `churn_columns.tsv` | Per-table overrides for those rules. |

## Steps

On each stack, from `$SOURCEROOT/server_apps/DB_maintenance/postgres`:

```bash
# stack without the change
DBNAME=zfindb OUTFILE=/tmp/before.csv HASHDIR=/tmp/before.hashes ./snapshot_table_summary.sh
# stack with the change
DBNAME=zfindb OUTFILE=/tmp/after.csv  HASHDIR=/tmp/after.hashes  ./snapshot_table_summary.sh
```

Put both snapshots (and hash dirs) where one stack can read them, then:

```bash
DBNAME=zfindb BEFORE=/tmp/before.csv AFTER=/tmp/after.csv OUT=/tmp/comparison.csv \
  BEFORE_HASHDIR=/tmp/before.hashes AFTER_HASHDIR=/tmp/after.hashes \
  ./compare_table_summaries.sh
```

`DBNAME` for the comparison can be any database psql can reach; the comparison
only uses temp tables and does not touch the data.

## Reading the report

One row per table, with `status` `added`, `removed`, `changed` or `unchanged`.

- `before_count`, `after_count`, `delta`: row counts.
- `rows_added`, `rows_removed`: rows whose full contents are in one database and
  not the other. A table rebuilt with new serial IDs shows every row here.
- `real_rows_added`, `real_rows_removed`: the same, leaving out `excluded_cols`
  (date/time columns, integer `id` / `*_id` columns, a sole integer primary key,
  plus `churn_columns.tsv` overrides). These are the rows whose meaning changed.
  Blank when the two snapshots left out different columns.

Without the hash dirs the report has counts and a changed / unchanged flag only.

## Comparing a few tables, row by row

When only some tables matter, name them with `TABLES`, and add `ROWS=1` to keep
each table's rows as well as their hashes. Then give the comparison a `ROWDIR`:

```bash
T=public.marker,public.db_link
# on each stack
DBNAME=zfindb OUTFILE=/tmp/before.csv HASHDIR=/tmp/before.hashes ROWS=1 TABLES=$T ./snapshot_table_summary.sh
DBNAME=zfindb OUTFILE=/tmp/after.csv  HASHDIR=/tmp/after.hashes  ROWS=1 TABLES=$T ./snapshot_table_summary.sh
# then
DBNAME=zfindb BEFORE=/tmp/before.csv AFTER=/tmp/after.csv OUT=/tmp/comparison.csv \
  BEFORE_HASHDIR=/tmp/before.hashes AFTER_HASHDIR=/tmp/after.hashes ROWDIR=/tmp/changed-rows \
  ./compare_table_summaries.sh
```

For each table with real churn, `ROWDIR` gets `<schema>.<table>.added.tsv` (rows
only in the after database) and `<schema>.<table>.removed.tsv` (rows only in the
before one). Rows are matched on their meaningful columns, so a row that only got
a new serial ID or timestamp is not listed; a row whose meaning changed shows up
once in each file. Every column is written, with a header line, tab separated,
with tabs, newlines and backslashes in values escaped as `\t`, `\n`, `\\`.

A name in `TABLES` that matches no table is an error. `ROWS=1` stores a full copy
of each table's data, so on a whole database it needs as much disk as the data
itself; use it with `TABLES`.

## Cost

On a full ZFIN database a snapshot with `HASHDIR` takes about 7 minutes and the
hash dir is about 4-5 GB. Without `HASHDIR` it is faster and writes only the CSV.
`SCHEMAS` (comma-separated allowlist) and `EXCLUDE` (regex of `schema.table`
names) narrow a snapshot.

## When the rules get a table wrong

If a table shows real churn that is only IDs or load bookkeeping, add an
`exclude` line for it to `churn_columns.tsv`; if a meaningful integer `*_id`
column is being left out, add an `include` line. See the comments in that file.

To see what the rules leave out for particular tables before adding a line, run
`churn_columns.sh` on its own (the snapshot normally runs it for you):

```bash
DBNAME=zfindb ./churn_columns.sh ui.term_phenotype_display public.marker
```

It prints one line per table, `schema|table|excluded_cols|meaningful_cols`, with
each column list `;`-separated.
