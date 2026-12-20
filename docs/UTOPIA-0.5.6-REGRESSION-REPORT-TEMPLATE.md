# 0.5.6 regression evidence (fill on disposable test worlds)

All rows start NOT RUN. PASS requires evidence (log/report path, versions, timestamps, measured invariants). Do not put player private data or launcher secrets in a shared report.

- HEAD / JAR SHA-256 / Java / Forge / dependency hashes:
- World copy ID / backup manifest / mapping evidence reference:
- Runtime authority mode / activation marker (must remain LEGACY for current candidate):
- Test date / clients / hardware / JVM flags / config / seed / route:

| Scenario | Expected | Result | Evidence |
|---|---|---|---|
| Gradle compile/resources + clean build + diff check | successful exit | NOT RUN | |
| Launcher identity/case/spoof | no unauthorized profile access | NOT RUN | |
| Legacy migration dry-run/prepare/verify/restore | no unresolved or lost data, repeat idempotent | NOT RUN | |
| Actual crash points + repeat recovery | coherent money/items/journal/stores | NOT RUN | |
| Reconnect/death/clone/autosave/dimension | persistence and correct death rules | NOT RUN | |
| Buy/sell/used lots, conflict/full inventory | exact NBT/caps, no debit on rejection | NOT RUN | |
| Contract complete/expiry/reward | exactly once, same rules | NOT RUN | |
| Safe slots/place/pack/breach/deposit/withdraw | ownership and contents correct | NOT RUN | |
| Antenna place/lock/return/expiry | ownership and attempt correct | NOT RUN | |
| Social links/map/rename | privacy, no dangling references | NOT RUN | |
| NPE/story/training/tutorial/handbook | §17.8, no regression | NOT RUN | |
| Offline/online admin audit | authorized, consistent, recoverable | NOT RUN | |
| Non-destructive disconnect provider | current playerdata persists and receipts match | NOT RUN | |
| SHOP30/IDLE30/TRADE10 | matching coverage + real MSPT/report | NOT RUN | |
| SAFES1/10/mixed | actual transactions, no errors | NOT RUN | |

## Comparable load results

| Mode | Seconds | Seed | Samples | Avg MSPT | p95 | p99 | max | TPS | Errors | Successful/attempted | Report |
|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---|---|
| SHOP30 | 600 | 550101 | | | | | | | | | |
| IDLE30 | 600 | 550101 | | | | | | | | | |
| TRADE10 | 300 | 550101 | | | | | | | | | |

Activation approval: BLOCKED until every mandatory gate is closed and runtime activation implemented. A report template is not evidence of a test.
