# ZFIN data load standards

ZFIN's data loads change curated data every week, mostly unattended. These standards say what every load must do so that its changes are correct, explainable and safe, and so that a person can find out afterwards what a load did and why.

They apply to every job that writes to the ZFIN database from an external source: NCBI Gene, Ensembl, UniProt, GAF and GPAD, the ontologies, GFF3, Panther, RNAcentral, Addgene, Alliance gene descriptions, OMIM, orthology, and any new load. Jobs that rebuild derived tables from ZFIN's own data (fast search, the UI tables) follow the same rules where they apply, mainly stability and safety.

The standards come from recent work:

- **ZFIN-10368** made the NCBI load and several table rebuilds stop deleting and recreating unchanged rows, and found real bugs only by comparing full runs.
- **ZFIN-10629** wrote the weekly Ensembl load with a pure-Java matcher, named outcomes, a removal cap, a dry run and per-assembly transactions. It is the closest to this standard today.
- **A survey of the other loads** (December 2026) found patterns worth adopting and gaps worth closing; both are listed below with their sources.

A companion plan, *Proving our data loads correct*, describes the case format and the testing plan for the NCBI load in detail. This document is the rule book; that one is the plan for the NCBI load.

## Values

Every load holds to fourteen values. The rules in the next section put each one into practice.

| Value | What it means for a load |
| --- | --- |
| **Correctness** | Its rules are agreed with curators, written down as cases, and checked on every run |
| **Stability** | Unchanged data stays unchanged: same ids, same dates, no rewrite. Running again on the same inputs changes nothing |
| **Respect for curation** | It never removes or overwrites a curator's work; it reports where it disagrees |
| **Ownership** | It knows exactly which rows it owns and touches nothing else |
| **Traceability** | Every row it writes leads back to the load, its publication, the run and the input files |
| **Auditability** | Each run records what it changed and why, kept over time |
| **Reproducibility** | Its inputs are archived with checksums, so any past run can be repeated |
| **Explainability** | Every decision carries a named rule, the same name in code, cases, reports and documentation |
| **Safety** | A bad input or a bug cannot silently damage data: dry run, caps, all-or-nothing writes, loud failure |
| **Observability** | Each run produces a report a curator can read: what changed, what needs attention, which inputs |
| **Performance** | It has a time budget, measured every run, and does no work for unchanged data |
| **Testability** | Its decisions can be tested without a database, and every change is checked against full data |
| **Operability** | One job, safe defaults, a runbook, and a way to undo a change of behaviour |
| **Downstream consistency** | The jobs and derived tables that depend on it are known and kept current |

## Rules

Each rule is a requirement a load must meet. R-numbers are used in the checklist and in pull request reviews.

### Stability

- **R1. Diff, then apply.** Compare what the source says with what ZFIN holds, and write only the differences. Never delete and reload rows that are unchanged.
- **R2. Keep identity.** A row that survives a run keeps its ZDB ID, its creation date and its attributions.
- **R3. Dates mean what they say.** A date written by a load is labelled as "first loaded" or "last confirmed", and the load keeps it true.
- **R4. A rerun changes nothing.** Running again on the same inputs and an unchanged database makes no changes. Any change on a rerun is a bug.

### Curation and ownership

- **R5. Ownership is data.** The rows a load owns are defined by its `load_publication` entries (managed flag, precedence). The load reads them from the table and refuses to run without them.
- **R6. Manual attributions.** A link with a manual (curator) attribution is never removed by a load, and the load never removes a manual attribution:

| The load's evidence on a manually attributed link | Action | Report |
| --- | --- | --- |
| Confirms it | Keep the manual attribution; add the load's | Listed as confirmed by the load |
| Contradicts it | Keep the link and the manual attribution; remove the load's attribution if present | Listed under needs curator review |
| Has no evidence either way | Keep the link and the manual attribution; remove the load's attribution if present, because the load withdraws a claim its evidence no longer supports (as it removes a load-only link) | Listed as unconfirmed, with whether the load's attribution was removed |

A contradiction is a signal for a curator to decide whether the manual attribution should go. The load does not decide that.

### Traceability and audit

- **R7. Attribute everything.** Every row a load creates carries the load's publication.
- **R8. Log every run.** Each run writes one row per input to `load_file_log`: file, release or version, md5, size, date, and whether it was a new input or a rerun.
- **R9. Record decisions.** Each run writes its decisions to a decision table (run, record, action, rule, evidence), kept across runs. A person can answer "when and why did this link appear or go?" from the table, without the job's logs.

### Inputs and repeatability

- **R10. Check inputs.** Verify each download against the provider's checksum where one exists, and refuse an empty or truncated input before anything is written.
- **R11. Archive inputs.** Keep every input of every run in the research archive (`/research/zarchive/load_files/<load>/<release>/`), with its md5. Jenkins artifacts are not an archive: they expire.
- **R12. Deliberate reruns are allowed.** A load can be run again on purpose on any archived input, the same release or an older one, through an explicit parameter. Local database changes since the last run may change the result; the report records the run as a rerun and names the release it repeats.
- **R13. Accidental steps back are refused.** If a load picks up an input older than the last one it processed without being asked to, it stops and says why.
- **R14. No hardcoded releases.** Release URLs and versions come from configuration or the provider's manifest, not from code.

### Safety

- **R15. Dry run.** Every load has a dry run that runs the real writes in a transaction and rolls them back, so its counts are real. A separate "report only" path is not enough: it can drift from what the load does.
- **R16. All or nothing.** A load's writes for one unit (the whole load, or one assembly) are one transaction. No commit before the main write, no commit per batch.
- **R17. Removal cap.** A run that would remove more than a set share of the rows the load owns (10% by default, a parameter) rolls back and fails.
- **R18. Fail loudly.** A failure fails the Jenkins job, after the report is written. A result that needs review has its own exit status.
- **R19. One run at a time.** Jobs that write the same tables never run concurrently.

### Explainability and observability

- **R20. A rule per decision.** Every add, removal, keep and hold carries a named rule, the same name in the code, the decision table, the report and the cases.
- **R21. Standard report.** Each run writes the shared report (`org.zfin.report.Report` and `ReportWriter`) with a before/after overview, a needs-attention section, the confirmed and contradicted manual links (R6), and the inputs with versions and md5s.

### Testing

- **R22. Decisions without a database.** Matching and decision logic runs on in-memory data, so it can be tested in milliseconds. Database access is limited to reading a snapshot and applying a plan.
- **R23. Cases.** Each rule curators agreed has at least one case in the YAML case format (see *Proving our data loads correct*), run in CI.
- **R24. Full-data checks.** Every PR that changes a load runs a differential job: `main` and the branch on the same database dump and archived inputs, compared by content, plus the rerun check (R4). After each production run, rule checks run and their results are emailed.

### Operations

- **R25. Performance budget.** Each load has a stated time budget, and the report shows the run's time per step.
- **R26. Runbook.** Each load has a short runbook: what it does, its parameters and safe defaults, how to rerun it, how to undo a change of behaviour, who to ask.
- **R27. Downstream jobs.** The jobs and derived tables that depend on a load are listed in its runbook and triggered, or kept current in place, after it.

## Checklist

Not every load can meet every rule at once, so the rules come in three tiers. A new load meets tier 1 before its first production run. An existing load meets tier 1 before its next change of behaviour is merged.

| Tier | Rules | What it buys |
| --- | --- | --- |
| **1. Safe** | R5 ownership, R6 manual attributions, R10 check inputs, R15 dry run, R16 all or nothing, R17 removal cap, R18 fail loudly, R19 one run at a time | A bad input or a bug cannot silently damage data |
| **2. Traceable and stable** | R1 diff then apply, R2 keep identity, R3 dates, R4 rerun changes nothing, R7 attribute, R8 log every run, R11 archive inputs, R12–R14 reruns and releases, R20 rule per decision, R21 standard report | Every change can be explained and repeated, and unchanged data stays put |
| **3. Proven** | R9 decision table, R22 decisions without a database, R23 cases, R24 full-data checks, R25–R27 operations | Behaviour is pinned by cases curators can read, and checked on every change |

A review of a load PR goes through the rules in order and marks each one met, partly met, not met or not applicable, with evidence (a file and line, a query, a run). The scores below use the same marks.

## Where loads stand today

Only the new Ensembl load reaches tier 1; every other load misses at least one safety rule. The scores come from a code survey in December 2026, not a full audit: each load's owner should confirm them.

| Load | Meets | Main gaps | Tier reached |
| --- | --- | --- | --- |
| Ensembl, `Load-Ensembl_w` (ZFIN-10629, in review) | R1 diff; R5 ownership; R10 provider md5s, refuses an empty or truncated xref; R13 refuses an older release; R15 dry run with real writes rolled back; R16 one transaction per assembly; R17 cap for links and transcripts; R8 `load_file_log`, gene2ensembl included; R20 outcome codes; R21 standard report; R22 pure-Java matcher | R9 no record of decisions across runs; R11 downloads overwritten by the next release; R12 no parameter for a deliberate rerun of an older release; R23 no cases; no cap on additions | Tier 1 |
| NCBI Gene, `NCBI-Gene-Load-Java` | R5 ownership enforced in SQL; R7; per-link `updates` rows; R1 and R2 once ZFIN-10368 (#2147) merges | R15 no dry run (`EARLY_EXIT` comes after two delete steps that commit); R16 several commits; R17 no cap; R11 inputs only as Jenkins artifacts; R8 md5 printed, not logged | Below tier 1 |
| UniProt, `Uniprot-Automatic-Load_w` | Writes only with `UNIPROT_COMMIT_CHANGES=true`; R16 one transaction; R11 dated release folders with md5 in `uniprot_release`; R13 refuses an older release; skips links already present; `updates` rows | R17 no cap in the main load; R12 an older release can't be rerun on purpose | Below tier 1 |
| GAF and GPAD, `Load-GAF-*`, `Load-GPAD-*` | R1 diff per source organization; R8 `load_file_log` with md5; skips unchanged files; holds back removals caused by rejected rows, warns above 10% | R16 commits per batch; R15 a separate report-only path; R11 inputs not archived | Below tier 1 |
| Ontologies, `Load-*-Ontology` | R16 one transaction with validation; version check; stable OBO ids; OBO files kept as Jenkins artifacts | R15 no dry run; R17 no cap; R8 no `load_file_log` | Below tier 1 |
| NCBI GFF3, `Load-NCBI-GFF3-File` | Truncates only after a successful download; R18 fails after writing the report | R1 truncate and reload; R16 commits per batch; R15, R17 none; R14 hardcoded release URL | Below tier 1 |
| Panther, `Load-Panther_m` | A before/after diff report | R5 and R6 deletes every Panther link whatever its attribution; R2 new ids every run; R16 no transaction, so a failed insert leaves the links deleted; R14 pinned to release 12.0 | Below tier 1 (being fixed in ZFIN-10368) |
| RNAcentral, Addgene | Inserts only links it doesn't have; counts per stage | R16 psql without a transaction (same pattern as Panther); R15, R17 none | Below tier 1 |
| Alliance gene descriptions | — | R15 `-commit` option never read; its update has no `WHERE`, so a gene missing from the file loses its description (ZFIN-10695); empty report | Below tier 1 |
| OMIM, orthology | R16 each SQL script is one transaction; state files copied to the research archive | Archive by `scp`; legacy report; not surveyed in depth | Below tier 1 |

## Patterns to reuse and to retire

Most rules already have a working example in one of our loads. A new or changed load copies these, not a fresh design.

The Ensembl classes named here arrive with ZFIN-10629 (#2159), and the ZFIN-10368 examples with #2147 and #2150; until those merge, read them on their branches.

| Pattern | Rule | Where to copy it from |
| --- | --- | --- |
| Dry run that runs the real writes and rolls back | R15 | `EnsemblLoadTask` (`DRY_RUN`, on by default in the Jenkins job) |
| Removal cap as a share of the load's own rows, rolling back that unit | R17 | `EnsemblGeneMatcher` (`MAX_REMOVALS`) |
| Holding back removals caused by rejected input rows; an exit status for "needs review" | R17, R18 | `GafLoadJob` (removal guard, exit code 2) |
| Ownership from `load_publication`, refusing to run without it | R5 | `loadNCBIgeneAccs.sql`, `EnsemblDatabase` |
| A manual link wins; only the load's attribution comes off a mixed link | R6 | `EnsemblGeneLoader` |
| Inputs checked against the provider's md5s; a pinned md5 for a frozen input; a sanity check of input size against the last run | R10 | `EnsemblLoadTask`, `EnsemblXrefGuard` |
| Refusing an older release than the last one processed | R13 | `EnsemblReleaseCheck`, `UniProtReleaseCheckTask` |
| Run log with md5, release and date; skip an input already processed | R8 | `load_file_log`, `DownloadService.downloadFileIfChanged` |
| Dated release folders with md5 | R11 | `UniProtReleaseCheckTask` |
| One transaction that also marks the release processed | R16 | `UniProtLoadService` |
| Delete only after the download succeeded; fail after writing the report | R10, R18 | `NCBIGff3Processor` |
| Update in place, keeping ids and rewriting nothing unchanged | R1, R2 | ZFIN-10368 (`loadNCBIgeneAccs.sql` in #2147, the UI indexers in #2150) |
| Shared report viewer with before/after overview | R21 | `org.zfin.report.Report`, `ReportWriter`, `EnsemblOverview` |
| Pure-Java decision logic, unit-tested; a few database tests for the writes | R22 | `EnsemblGeneMatcher` and its tests |

Patterns to retire as loads are changed:

- **Delete and reload** of rows that didn't change: Panther, GFF3 staging, NCBI before ZFIN-10368.
- **psql without a transaction**, or commits per batch: the Groovy loads, GAF, GFF3.
- **A dry-run flag that doesn't stop writes**: Alliance `-commit`; NCBI `EARLY_EXIT`.
- **A separate report-only code path** instead of a rolled-back real run.
- **Jenkins artifacts or `scp` copies as the input archive.**
- **Hardcoded release URLs and versions.**
- **Refusing every older release**, which blocks deliberate reruns: replace it with R12 and R13.

## Adoption and open questions

Loads come up to standard one at a time, starting with the ones that change the most data. Shared pieces are built once and reused.

1. **Fix the two bugs now:** Panther's missing transaction (ZFIN-10368) and the Alliance update without `WHERE` (ZFIN-10695).
2. **Ensembl (ZFIN-10629):** audited against these rules before review; next, the decision record (R9) and the first cases (R23). Its matcher needs no database, so it is the trial load for the case format.
3. **NCBI Gene:** after ZFIN-10368, tier 1 first: a real dry run, one transaction for all writes, a removal cap, archived inputs. Then the manual attribution rule (R6) and the plan in *Proving our data loads correct*.
4. **Shared pieces,** built with the first load that needs them and then reused: the decision table (R9), the input archive layout and its `load_file_log` rows (R8, R11), the rerun parameter (R12), the differential job (R24), and the case runner (R23).
5. **The other loads,** each at its next change: tier 1 before the change merges.

Open questions:

- **Decision table:** one shared table for all loads, or one per load? How long is it kept?
- **`updates` rows:** keep writing them alongside the decision table, or replace them?
- **Removal cap defaults:** is 10% right for every load, or does each set its own?
- **Archive:** is the research archive the right home for every load's inputs, and who owns its retention?
- **Derived-table jobs** (fast search, UI tables): which rules apply to them?
- **Sign-off:** who agrees a rule or a case on the curator side for each load?
