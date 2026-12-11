# Comparing two databases table by table

Use this to see what a change did to the data: snapshot the database on a stack
without the change and on one with it, after running the same load or job on
both, then compare the two snapshots. It covers every table, so it also shows
side effects on tables the change was not meant to touch.

The commands are in `server_apps/DB_maintenance/postgres/`; the code behind them is
in `source/org/zfin/db/snapshot/`.

| Command | What it does |
|---|---|
| `snapshot-table-summary` | One row per table: row count, a hash of its contents, and a "real" hash that leaves out surrogate IDs and timestamps. With `--with-hashes`, also the sorted per-row hashes, for exact row counts in the comparison; with `--with-rows`, also the rows themselves. |
| `compare-table-summaries` | Compares two snapshot directories into a per-table report and prints a summary. Needs no database. |
| `churn-columns` | Shows which columns the real hash leaves out for a table. |

They connect to the stack's own database (`JDBC_URL` from `zfin.properties`), so
there is nothing to configure when you run them on the stack. They are Groovy
launchers over compiled classes: the stack needs `gradle dirtycopy` (or a normal
build and deploy) done once after the code changes, so the classes and
`churn_columns.tsv` are in `WEB-INF/classes`.

> The old `snapshot_table_summary.sh` / `compare_table_summaries.sh` /
> `churn_columns.sh` scripts and their environment variables (`OUTFILE`,
> `HASHDIR`, `ROWDIR`, `BEFORE`, `AFTER`, ...) are gone; use the flags below.

## Steps

On each stack, from `$SOURCEROOT` (which is where `z run --` starts):

```bash
# stack without the change
z run -- ./server_apps/DB_maintenance/postgres/snapshot-table-summary --with-hashes --outdir cmp-out/before
# stack with the change
z run -- ./server_apps/DB_maintenance/postgres/snapshot-table-summary --with-hashes --outdir cmp-out/after
```

Inside a container, drop the `z run --`. Use a path inside the worktree, as above:
`z run` starts a fresh container (`--rm`) in `$SOURCEROOT`, which is the worktree,
so files written there land on the host, while anything under `/tmp` is gone when
the command exits. `--outdir` is created, with parents, by the command itself, so
it belongs to whoever runs it. `cmp-out/` is untracked: delete it when you are done. There is no default output
location: without `--outdir` the command stops with an error rather than writing
into the current directory.

To compare two stacks, copy one stack's snapshot directory into the other's
worktree with `cp -r` (not hard links: the files belong to the container user, and
the kernel refuses hard links to files you do not own), so both are under
`cmp-out/` in one worktree. Then:

```bash
./server_apps/DB_maintenance/postgres/compare-table-summaries \
    --before cmp-out/before --after cmp-out/after --out cmp-out/diff
```

Each snapshot directory looks like this:

```
summary.csv                              one row per table
hashes/<schema>.<table>.md5              sorted per-row hashes          (--with-hashes)
hashes/<schema>.<table>.real.md5         same, meaningful columns only  (tables with churn columns)
rows/<schema>.<table>.rows.tsv           every row, keyed by real hash  (--with-rows)
```

and the comparison writes `comparison.csv` (plus `rows/`, see below) under `--out`.
A snapshot directory that already has a `summary.csv` is not overwritten unless
you add `--force`.

Options of `snapshot-table-summary` (each flag wins over its environment variable,
shown in brackets; the variables exist so a wrapper can set them once):

| Flag | |
|---|---|
| `--outdir DIR` | where to write (required) `[OUTDIR]` |
| `--tables a.b,c.d` | only these `schema.table` names; a name that matches no table is an error `[TABLES]` |
| `--schemas s1,s2` | only these schemas (default: all user schemas) `[SCHEMAS]` |
| `--exclude REGEX` | skip tables whose `schema.table` matches `[EXCLUDE]` |
| `--with-hashes` | also write the per-row hashes |
| `--with-rows` | also write every table's rows; implies `--with-hashes` `[ROWS=1]` |
| `--force` | replace an existing snapshot in `--outdir` |
| `--registry FILE` | churn column rules (default: the bundled `churn_columns.tsv`) `[REGISTRY]` |
| `--db`, `--host`, `--user`, `--jdbc-url` | another database than the stack's own `[DBNAME, PGHOST, PGUSER]`; `PGPASSWORD` is used if set |

## Reading the report

One row per table, with `status` `added`, `removed`, `changed` or `unchanged`.

- `before_count`, `after_count`, `delta`: row counts.
- `rows_added`, `rows_removed`: rows whose full contents are in one database and
  not the other. A table rebuilt with new serial IDs shows every row here.
- `real_rows_added`, `real_rows_removed`: the same, leaving out `excluded_cols`
  (date/time columns, integer `id` / `*_id` columns, a sole integer primary key,
  plus `churn_columns.tsv` overrides). These are the rows whose meaning changed.
  Blank when the two snapshots left out different columns.

Without `hashes/` in both snapshots the report has counts and a changed /
unchanged flag only. Duplicate rows are counted: losing one of two identical rows
is one row removed.

## Comparing a few tables, row by row

When only some tables matter, name them with `--tables` and add `--with-rows`:

```bash
T=public.marker,public.db_link
# on each stack
./server_apps/DB_maintenance/postgres/snapshot-table-summary --tables $T --with-rows --outdir cmp-out/before
./server_apps/DB_maintenance/postgres/snapshot-table-summary --tables $T --with-rows --outdir cmp-out/after
# then
./server_apps/DB_maintenance/postgres/compare-table-summaries --before cmp-out/before --after cmp-out/after --out cmp-out/diff
```

For each table with real churn, `cmp-out/diff/rows/` gets `<schema>.<table>.added.tsv`
(rows only in the after database) and `<schema>.<table>.removed.tsv` (rows only in
the before one). Rows are matched on their meaningful columns, so a row that only
got a new serial ID or timestamp is not listed; a row whose meaning changed shows
up once in each file. Every column is written, with a header line, tab separated,
with tabs, newlines and backslashes in values escaped as `\t`, `\n`, `\\`.
`--no-rows` skips these files.

`--with-rows` stores a full copy of each table's data, so on a whole database it
needs as much disk as the data itself; use it with `--tables`.

## Cost

On a full ZFIN database a snapshot with `--with-hashes` takes about 7 minutes and
the hash directory is about 4-5 GB. Without it the snapshot is faster and writes
only `summary.csv`. The hashing and sorting happen in Postgres and the results are
streamed to disk, so the JVM's memory use does not grow with table size.

## When the rules get a table wrong

If a table shows real churn that is only IDs or load bookkeeping, add an
`exclude` line for it to `source/org/zfin/db/snapshot/churn_columns.tsv` (then
`gradle dirtycopy`, or pass `--registry FILE`); if a meaningful integer `*_id`
column is being left out, add an `include` line. See the comments in that file.

To see what the rules leave out for particular tables before adding a line:

```bash
./server_apps/DB_maintenance/postgres/churn-columns ui.term_phenotype_display public.marker
```

It prints one line per table, `schema|table|excluded_cols|meaningful_cols`, with
each column list `;`-separated.
