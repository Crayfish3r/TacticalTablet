# 05 Performance acceptance — NOT RUN on dedicated server

Use the previous stable runtime and patched runtime in **separate disposable copies** of the same initial world, with identical Java/Forge/JAR dependencies, configuration, memory/flags, hardware, route, actor equipment, market stock/lot fixtures, real operator and seed 550101. Record HEAD and JAR SHA-256. No production world reset. Use a provider with nondestructive disconnect and verify playerdata + receipt persistence. The old advancedfakeplayers remove deletes `.dat`/`.dat_old`; do not use that path for persistence checks. The separate LoadTest source is not in this checkout, so no replacement driver is supplied. If a safe driver is unavailable, mark automated comparison BLOCKED; use controlled real clients for functional acceptance. Historical numbers are single runs, not a statistical baseline for the new hardware/driver. Re-run matched baseline and candidate >=3 times each, alternate order, warmup 30s and record coverage. Do not mix authority modes (legacy vs JSON) in a comparison of this patch.

| Historical mode (§18.2) | Seconds | Samples | Avg MSPT | p95 | p99 | max | Report suffix |
|---|---:|---:|---:|---:|---:|---:|---|
| SHOP1 | 60.048 | 1200 | 2.424 | 3.083 | 3.592 | 28.093 | 1797710840256-shop |
| SHOP10 | 120.049 | 2400 | 3.281 | 4.144 | 4.614 | 21.437 | 1797710938797-shop |
| SHOP30 | 600.001 | 11999 | 4.882 | 6.107 | 6.832 | 95.596 | 1797711162495-shop |
| IDLE30 | 600.049 | 12000 | 3.478 | 4.413 | 4.875 | 39.466 | 1797712096568-idle |
| TRADE10 | 300.051 | 6000 | 3.766 | 6.153 | 12.722 | 27.227 | 1797713770682-trade |

Use `/utopia perf reset`, `/utopia perf on`, measure, `/utopia perf off`, `/utopia perf report` with the same sequence/timing on both builds. Save full report and load-driver coverage. The 12,000 sample MSPT and 1,024 sample most-other metric percentile windows are recent, not entire session. Nested inclusive timers must not be added together. Leave perf off outside measurements.

| Mode / repeat | Build / authority | Seconds / samples | Coverage / online | avg/p95/p99/max MSPT | SHOP_REFRESH ms/tick / n | USED_REFRESH / USED_OFFERS ms/tick | MARKET_LOTS_VISITED | SHOP_CHANGED/UNCHANGED | packets & bytes | committed / attempted / save errors | report |
|---|---|---|---|---|---|---|---|---|---|---|---|
| SHOP30 / 1 | baseline | | | | | | | | | | |
| SHOP30 / 1 | candidate | | | | | | | | | | |

Copy rows for 3+ repetitions of SHOP1/10/30 (0, 48, 128 lots, ready/pending mix and station distribution fixed), IDLE30 and TRADE10; SAFES/mixed when safe driver and coverage available. Compare median and range across runs, per-refresh mean and total/ms per tick. The historical SHOP30 45,000 refreshes, 44,700 unchanged, 300 snapshots and 9,000/9,000 checks are reference coverage. MARKET_LOTS_VISITED now counts station-ready entries in indexed usedOffers; index build scans all lots once and is included in SHOP_REFRESH. Compare time and coverage, not count alone. SHOP30 p95 6.107 and p99 6.832 are reference only; full load goal p95 <50 ms is not a guarantee. A difference smaller than repeat variability is inconclusive. Require no lost items, duplication, invalid stock or save errors, no unexpected packet drops, no changed prices/restrictions, no repeatable slowdown without explanation.

Functional checks on real client/server (all NOT RUN): initial shop open; unchanged refresh and explicit reply/resync; change balance/reputation/special access; stock/intake/route deadlines; buy/sell exact lots with caps, different variants and documents, same-ID lot replacement, pending release, zero shelf, full inventory, stale revision, failed commit; buyback rounding including multiple packs; menu close/reopen, reconnect/death/dimension; all three stations and EDIK; quest/ambush/half-bar/attachment/backpack cases; safe availability and unrelated contract/antenna/people/incident regressions. Confirm actual durable receipts and stock after restart; do not delete live files. Check baseline instrumentation and no new writes. If a regression appears, stop rollout; use code rollback and isolate cause before changes to persistence. Stage 03 runtime integration and stage 04 migration acceptance remain mandatory for release.
