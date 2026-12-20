# Utopia 0.5.6 — 06.4 Final Stability

Base: `8a8f2aa32af54463d88ff53e0045d4969d7d87a6` (Migration & Administration Activation), tree `e23da2387e1eb2b0fca083bf9ce76d117951492b`. Version remains 0.5.6. Source delivery is not production acceptance. This patch does not touch any running server, GitHub branch, or world.

## What changes

- Main-thread admission preflight at the already existing PlayerList.placeNewPlayer mixin, before vanilla loads playerdata. Network-thread name/UUID check stays immutable. No legacy fallback in named worlds. Reject another online entity with the same locator. Verify a bounded current `.dat` (UUID, inventory structure, Utopia receipt, absence of legacy wallet/boundary keys), or an explicitly virgin enrollment without `.dat_old`. For this schema, revision 0 has no `UtopiaProfileTxn`; every later committed revision must have a non-null receipt. This is a coarse invariant, not proof that arbitrary mixed backups with two non-null receipts agree.
- `EnrollmentTicket`: atomic `.new` -> `.used` before writing the first vanilla baseline, directory force in strict mode. Consume old 06.3 tickets on valid existing baselines too. If the process dies between consuming and publishing the baseline, the player remains blocked; restore the pre-enrollment full copy. Never manually recreate a ticket or remove a receipt to get past a guard.
- `ActivationTool` offline verify now uses the same baseline rule. Missing existing playerdata never resets a JSON profile.
- `setup_world.py`: convenience `identity`, `migrate`, `fresh`, `verify` commands. `migrate` runs the existing 04/06.3 prepare+activate workflow. `fresh` uses `FreshWorldTool` to convert stable, initialized, player-free global stores from an actual seed boot. No manufactured market stock, no in-place reset, no fabricated vanilla inventory. Both commands publish only to a new directory. The old map stays unchanged. `fresh` refuses any existing entries in playerdata, stats, advancements or utopia; prior market wallet tokens, used lots, port/pressure leases, safes or antenna entries; mismatching market mirrors; unstable or unsupported store versions. It does not scan all region files or other mods' private stores; use a genuinely pristine map and inspect its contents.
- The 06.3 marker and ownership schemas are unchanged. Existing activated worlds are not migrated again. Update the JAR after a stopped coherent backup. Prior stage rollback is not an allowed way to revert a named world to NBT.
- Exact source installer refreshes the migration source hashes to the actual new persistence set. No balance or game content changes, no new production dependency, no packet change. The new tools are offline only.

## Installation into the repository

Extract `utopia_wallet064`. From the repo root:

```powershell
py -3 "C:\Users\makar\OneDrive\Рабочий стол\utopia_wallet064\install.py" --repo . --check
py -3 "C:\Users\makar\OneDrive\Рабочий стол\utopia_wallet064\install.py" --repo . --apply
powershell -ExecutionPolicy Bypass -File .\tools\testing\final-stability.ps1
.\gradlew.bat compileJava processResources
.\gradlew.bat clean build
git diff --check
git status --short
```

Stop on any nonzero exit; do not skip a failed probe, source hash or mixin failure. Installer has `--diff` and `--rollback` (source only, same HEAD, no newer edits). The server/client JAR is expected under `build/libs/utopia-0.5.6.jar`. Build with the original project dependencies. Use same game version and compatible Forge/modpack on test client/server. Java 17+ JDK on PATH for tools (`java -version`, `javac -version`), Python 3.9+ with `py -3` on Windows or `python3` on Linux. No remote commit/push performed.

## Server setup — use the correct branch

The server owner states that the server has not opened to the public and only their account has been present. This does not prove that the on-disk market and playerdata are empty. Do not copy the disposable artificial-load world (Advanced Fake Player deletes `.dat` on remove). Do not manually delete individual playerdata, receipts, safe files or market files. Do not use the tools against a running world. Keep the entire old world and server configuration/modpack in a separate backup. Keep direct unauthorized network connections blocked; launcher-only acknowledgment is not authentication.

All commands below use example Windows paths. Set actual paths. The source should be the complete world named by `level-name` in the stopped server's `server.properties`. The destination must be absent. Paths of source, bundle and destination cannot overlap. Put backup outside the running world. Run migration with the patched source checkout, not a random old script. For a strict Unix destination filesystem use default `REQUIRE_DIRECTORY_FORCE`; on Windows use explicit `--process-crash-only` if directory fsync is unavailable. The latter is a process-crash guarantee only, not a power-loss guarantee. Use a filesystem supporting atomic rename and file locking; no network/cloud-synced world folders.

### Case A — one existing profile: recommended if your current `.dat` is present

Stop server. Make a separate full server backup. If the legacy market/safes/antennas are not checkpointed, use the matching code in legacy mode on an isolated copy, start, stop normally, retry; never manually delete receipts. If source already has activation-063.json, skip migration and use the named-world update procedure below. If old `.dat` is missing and old market tokens exist, migration must fail; preserve evidence and restore a matching complete backup.

From the patched repository (examples):

```powershell
$server = "D:\UtopiaServer"  # replace with your actual directory
$world = Join-Path $server "world"
$named = Join-Path $server "world_056"
$bundle = "D:\UtopiaBackups\utopia056-migration"  # parent directory must exist
$mapping = Join-Path $server "identities-056.tsv"
Get-ChildItem (Join-Path $world "playerdata") -Filter *.dat
$nick = Read-Host "Exact nickname authenticated by launcher"
$id = Read-Host "Exact UUID of your current .dat (without extension)"
py -3 .\tools\migration\setup_world.py identity --nick $nick --uuid $id --output $mapping
```

Use the verified binding from launcher/server log, not an arbitrary UUID or nickname guessed from a file. If there are multiple actual players, supply a TSV row for every verified locator as documented in 06.3; do not assign all files to the one account. Each row is `<canonical UUID><TAB><exact nickname><TAB><evidence label>`, UTF-8 no BOM. Do not add a credential. For a genuinely uninitialized vanilla file with no Utopia wallet, the existing migration may refuse admission; initialize it with the matching legacy server first or use a pristine source map. The original source is never edited by the tools.

For Windows, if directory forcing is not supported:

```powershell
py -3 .\tools\migration\setup_world.py migrate --world $world --mapping $mapping --bundle $bundle --destination $named --server-stopped --launcher-only I_VERIFY_LAUNCHER_ONLY_ACCESS --process-crash-only
py -3 .\tools\migration\setup_world.py verify --world $named --server-stopped
```

On Linux remove `--process-crash-only` when using a filesystem supporting directory force. A successful migrate means `MIGRATION COMPLETE ON COPY` and structural validation. `world_056/utopia/activation-063.json`, `identities.tsv`, `players/<Nick>.json`, `transactions/active-v1.wal` must exist. Retain the source and verified bundle. The complete original player inventory/other mods are preserved except the explicit Utopia authority fields; the original `.dat_old` is retained in backup and not copied as an active legacy fallback. The game itself has not yet been accepted.

### Case B — clean launch, no previous players

Use the original pristine map in a dedicated test server copy. Do not erase current world files to make it meet this condition. If the three Utopia global stores do not exist yet, boot the final JAR once on this pristine map in legacy mode with external access blocked and no logins (no activation marker). Wait for `Done`, issue `stop` from console, verify the seed stores exist (`data/utopia-market.json`, `.bak`, `.sha256`, `utopia-safes054.dat`, `utopia-antennas.json`). This is necessary because the real catalog and world configuration seed the economy. The source map must not have a prior Utopia profile or owner state; if fresh mode refuses, do not bypass the guard. Use Case A or another genuinely pristine map. Do not start the seed map with players connected.

Create identity TSV with exact launcher-provided technical UUID. If and ONLY if the server uses standard vanilla offline UUID derivation for authenticated nicknames, the helper can calculate it:

```powershell
$nick = Read-Host "Exact nickname authenticated by launcher"
$mapping = Join-Path $server "identities-056.tsv"
py -3 .\tools\migration\setup_world.py identity --nick $nick --vanilla-offline-id --output $mapping
```

Otherwise use `--uuid` with the actual launcher/server UUID. A preauthorized TSV may contain multiple verified rows. The nickname is the profile key; UUID merely locates vanilla files and compatibility projections. No automatic provisioning from arbitrary login names.

Read `startingCents` from `$world/serverconfig/utopia-shop.toml` (default 1000 = $10.00); use your intended unchanged value. For example, when it is 1000:

```powershell
py -3 .\tools\migration\setup_world.py fresh --world $world --mapping $mapping --destination $named --starting-cents 1000 --server-stopped --launcher-only I_VERIFY_LAUNCHER_ONLY_ACCESS --process-crash-only
py -3 .\tools\migration\setup_world.py verify --world $named --server-stopped
```

Again omit crash-only on strict supported Linux. Expected `PUBLISHED FRESH NAMED COPY`. New profiles have revision 0 and exactly the requested starting cents; `.new` ticket; no `.dat` until authenticated first login. The `fresh` command is NOT a reset command. It does not touch the previous map. If source contains any player files, even a lone `.dat_old`, it refuses. Use migration instead.

### Case C — world already activated by 06.3

Stop it, preserve a complete copy, run `setup_world.py verify --world <copy> --server-stopped`. If WAL is pending, offline verify blocks; on a complete recovery copy start the matching final code (startup must recover before reads), stop, verify again. If recovery rejects unrelated generations or missing data, preserve files and inspect log; don't rerun migration/rename/reset. No in-place reactivation.

## Launch and manual acceptance

1. With server stopped and backup preserved, replace old Utopia JAR with the new one; exactly one Utopia JAR in `mods`. Replace client JAR as well. Keep Spark optional; remove old LoadTest/Advanced Fake Player. Keep current modpack and config; old load tests are not a 0.5.6 acceptance gate.
2. Select `level-name=world_056` in `server.properties` (actual destination name). Keep `online-mode=false` as designed, enforce launcher authentication server-side/gateway, block bypass/direct access. Maintain whitelist as extra access control, not authentication. OP4 for admin test account. No other external players yet. If test launch fails, stop and retain `logs/latest.log`, crash report, complete copied world; do not attempt repairs by deleting data.
3. Console log must contain `Utopia NAME_JSON active: ... admitted profiles, recovery=..., audit=..., durability=...` and `Done`. `recovery=NONE` for newly created worlds; COMMITTED/ABORTED only on a recovery scenario. No `MixinApplyError`, `InvalidInjectionException`, legacy fallback, receipt mismatch, poisoned state, or persistence exception. Check `/utopia data migration status`, `/utopia data audit` (0 unresolved intents). If commands absent or log lacks NAME_JSON, stop: wrong world or JAR.
4. Log in using launcher, exact registered name. On fresh setup inspect `utopia/players/<nick>.json`, `.used` (no `.new`), `<UUID>.dat`. Check starting cents and revision with `/utopia player info <nick>`. On migration check old balance, rep, inventory. Ordinary profile data must only be authoritative in JSON; vanilla `PlayerPersisted` retains `UtopiaProfileTxn`, not old balance/journal. Check onboarding/spawn, tablet, shop. Reject a login with an unregistered/case-altered nickname on isolated copy, and verify no new JSON or playerdata. Don't simulate actual identity spoofing on live server.
5. Buy/sell an ordinary item, sell used item with distinctive NBT if available, verify balance+stock+actual item count. Complete at least one contract and check reward/rep/history once. Start and cancel another; relog; verify active/closed state. Complete onboarding before trying ordinary-contract restricted features; do not bypass NPE protection.
6. Buy safe using earned funds or audited OP4 balance update while actor is offline. Place in permitted neutral area. Deposit two stacks, withdraw one, close and reopen, pack empty safe and place again. Check private map pin and one lifetime slot per station. Check antenna placement/search/cancel/pickup if eligible. Trade and safe/antenna commits should not create a second NBT wallet.
7. On test copy, die normally (not creative/spectator), respawn on Hill; verify expected kit once, retained balance/rep/history, no duplicate kit after relog, pending kit if full inventory. For end-return clone test, only when reachable without unrelated gameplay changes. Test reconnect and graceful restart twice; inspect JSON revisions/market stocks and inventory.
8. Log out, console `/utopia player balance set <nick> 250.00 acceptance-test` and `/utopia player reputation set <nick> HILL 250 acceptance-test`, verify info and `/utopia data audit`. These are example test values, not production balance choices; record original values and restore via audited commands if desired. Balance is dollars, JSON stores cents. Test online mutation rejected. Check next login shows intended balance and market telemetry updated. Backup command read-only profile copy; full world backup remains necessary. Rename stays dry-run.
9. Stop normally and run `setup_world.py verify --world $named --server-stopped`. Save logs, copy world. On an ISOLATED additional copy only, test unclean process termination after an ordinary confirmed transaction, restart and verify. Do not claim a pending-WAL power-loss test from this; detached failpoint tests cover prepared scenarios. If testing missing `.dat`, move it to a separate safe location only on a disposable complete copy, keep JSON and all stores, and verify login fails without resetting profile; then discard test copy, do not mix individual files into active world. Never delete current production playerdata. The new code checks corrupt/missing inventory pre-placement.
10. Optional `/utopia perf` and Spark for ordinary play; record MSPT but no new performance target asserted. Acceptance requires all relevant functional checks, no persistence errors and no lost/duplicated rewards/items. Open to additional players only after verifying the launcher boundary and all required features.

New accounts: stage 06.3's batch `activate_world.py enroll --world <stopped named copy> --mapping <extra.tsv> --destination <new copy> --starting-cents <configured cents> --server-stopped --launcher-only I_VERIFY_LAUNCHER_ONLY_ACCESS` remains the explicit offline procedure; never hand-edit mapping/hash or existing JSON. This patch does not implement a launcher API or automatic creation for unknown accounts. A production rollout with frequent registrations needs an authenticated provisioning flow. Renaming is not automated. Do not use old fakeplayer provider on the live named world. `PlayerDataStore` backup/WAL retention must be monitored; never remove current receipts. Existing backup policy writes complete profile backups per revision; performance not remeasured.

Rollback: if no one has played on the new world, stop, restore old JAR/config/complete original directory and select original `level-name`. If play occurred, restoring the old snapshot loses subsequent progress; choose explicitly. Never mix old JAR with activated JSON files, never rollback only one participant. Retain failed world and logs for diagnosis. No runtime source commit/push by installer.
