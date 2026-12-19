# Utopia 0.5.6 / 01 — Player Data Foundation (candidate)

## Scope and pinned source audit

Base `c21877704f7b57eebf5ff36b75dba014952c2fcf` (`utopia loadtests`, branch Utopia), checked via GitHub connector. `AGENTS.md` blob `79a2a92b516ac3b7895b195ce21bc4fbf05847d4`, gradle.properties 0.5.5 / Java 17 / Forge 47.4.20. Current PlayerWallet and DurableFiles already contain Performance instrumentation. No existing Java file, configs, mods, packet IDs or versions are changed. This candidate is intentionally disconnected from the Forge lifecycle. It creates no live profiles on startup. Do not use the store as an alternate economy or migration write tool. Stage 02–04 must establish the multi-store commit protocol and audit all durable owner references before activation.

Actual file inspections (pinned source snippets and, for PlayerWallet/DurableFiles/TransactionService, full files):

| Area | Evidence from HEAD | Stage 01 / follow-up |
|---|---|---|
| `shop/PlayerWallet.java` | `CENTS`, `TX`, `UtopiaContracts` under ForgeData/PlayerPersisted; validates delivery/story/active/rep; `save` publishes whole vanilla player NBT, inventory included; `savedTokens`, `checkedWallet`, `initialize` | Extract only these Utopia fields; legacy whole journal preserved as typed tree. Wallet remains authority. Never fabricate starting money on a missing profile. |
| `shop/TransactionService.java`, `shop/Market.java`, `shop/MarketStore.java` | `progress` wraps Antennas → Market → PlayerWallet; prepared market previous/next, token, UUID actor, walletTokens; head and mirror; `Market.stop()` deliberately preserves recovery evidence; `PressureRun.owner` UUID | Read-only market mirror/digest and receipt comparison including resolved prepared generation. No market mutation. Stage 02 must rework commit point; stage 03 must handle pressure owner, markers, old reference semantics. |
| `persistence/DurableFiles.java`, `Performance.java` | force+atomic replace, post-move directory force warning; baseline instrumentation | Standalone equivalent, no new dependency. In production integrate with existing instrumentation, don't remove old timers or treat directory sync failure as rollback. |
| `shop/SafeStore.java`, `Safes.java` | `Key(UUID owner,int slot)`, UUID token, actor, old/new, receipt `safeTxn054`; two slots, item owner `UtopiaSafeOwner`; synthetic test owner | Preserve receipt and inspect owner IDs of checkpoint. Refuse prepared safe store until original recovery; synthetic admin test owner excluded. No change to contents or keys. |
| `shop/Antennas.java`, `AntennaStore.java`, `FieldWork.java` | `Installation(id,owner,site,job,attempt,...)`, actor and `antennaTxn`; current `Antennas.start` may discard missing owner search | Read-only owner check, refuse prepared antenna; no live rewrite. Stage 02/03 must handle missing owner without discarding recoverable state. |
| `shop/Contracts.java`, `ContractBook.java`, `ContractItems.java` | login/logout/session keyed UUID, respawn, UUID-based deterministic rotation, cargo `UtopiaCargo`, attempt UUID | Distinguish runtime UUID, persisted owner, independent tokens; keep current rotation for active historical period on migration, define explicit new rotation policy later. Do not globally replace UUID. |
| `shop/Delivery.java`, `StoryRework.java`, `TutorialService.java`, `NewPlayerExperience.java`, `TrustStory.java`, `TrustTasks.java`, `TrainingProgress.java` | `delivery31`, `story055`, `tutorial055`, `npe05Completion`, `Trust034`, `EdikTraining`; sample `UtopiaPortFinder` tied to current UUID | Preserve all journal fields including unknown and legacy; offline validation of known story shape, phases, token, timers and pending completion. Real PlayerWallet validation still required before activation. |
| `shop/People.java`, `Waypoints.java` | journal `contacts` boolean keys UUID; `mapPins`; roster/positions UUID on wire | Read-only contact mapping check; preserve full mapPins; online network UUID can remain technical. |
| `shop/RefugeeQuest.java`, `RefugeeWreck.java`, `RefugeeLoot.java`, `AmbulanceQuest.java`, `Shipment.java` | `RefugeeQuest054`; saved wreck owner UUID; items `UtopiaRefugeeOwner`, `UtopiaRefugeeAttempt`; ambulance/shipments have independent UUID attempts | Preserve journal and independent UUIDs; world saved data, NPCs and embedded item-owner references require stage 03/04 explicit mapping, NOT rewritten by this package. |
| `boundary/CityBoundaries.java` | Direct ForgeData keys `utopiaPvpVisit`, `utopiaPendingHillSpawn`, `utopiaPendingDeathKit`; firstJoin uses vanilla playerdata | Preserve three direct Utopia keys separately; decide death/spawn and grace lifecycle on stage 02/03, avoid duplicate kits. |
| `boundary/Incidents.java`, `crate/DeathCrateEntity.java`, `Utopia.java` | event visitor/runtime UUID and world lifecycle; no new wiring | Actual saved chunks/entities/item NBT and wider source search are still needed; do not claim complete world migration. |

This is a **targeted source inventory, not a full checkout-wide proof**. Not all callers (SafeMenu, packet handlers, other Forge capabilities/mixins, lifecycle events, `PlayerRules`, all item owner fields and world files) have been read in full. Before 02/03 run a complete local source scan (see below) and classify every match. No default-branch GitHub code search was substituted for Utopia. Local uncommitted changes are unknown. No real launcher identity export or world was provided. Never infer identity from an offline UUID alone or trust unverified usercache.

```powershell
# Inventory exact current checkout (not backups or legacy/).
git grep -n -E 'getPersistentData|PERSISTED_NBT_TAG|PlayerPersisted|ForgeData|SavedData|getWorldPath|NbtIo|putUUID|getUUID|getStringUUID|\.getGameProfile\(|UUID\.nameUUIDFromBytes|PlayerEvent\.' -- src/main/java/com/makar/utopia
```

## Schema 1 (provisional until stages 02–04)

Example logical shape, not an actual existing profile:

```json
{
  "schemaVersion": 1,
  "username": "Player01",
  "revision": 0,
  "economy": {"balanceCents": 1000},
  "journal": {"type": 10, "value": {"rep_HILL": {"type": 3, "value": 5}}},
  "marketReceipt": null,
  "boundary": {"type": 10, "value": {}}
}
```

The full journal is authoritative only within a detached candidate; no duplicated rep/statistics fields. Explicit NBT IDs 1 byte, 2 short, 3 int, 4 long, 5 float, 6 double, 7 byte array, 8 string, 9 list (`elementType`, `elements`), 10 compound, 11 int array, 12 long array. Float/double raw IEEE-754 bits hex, including NaNs and signed zero. Empty list type retained. UUID stays exact int[4]. Strings use escaped UTF-16 code units where needed for modified UTF-8 NBT. Numbers are JSON integers; use a signed 64-bit safe parser, not JS Number or spreadsheets for large integer edits. Unknown journal keys retained with exact types; no copy of vanilla inventory, other mods' ForgeData or their capabilities, except existing Utopia-owned legacy journal subtrees (e.g. legacyTabletBackup). Semantic NBT round-trip, not byte-for-byte gzip/compound ordering or original NBT root name. Case compare via Locale.ROOT, canonical filename spelling from verified nickname; ASCII 3–16 and Windows reserved names rejected (policy must be confirmed against launcher). No rename here. No default auto-create on load error.

JSON 16 MiB, depth 128, node budget 1M; NBT 32 MiB compressed and expanded, depth 40, nodes 200k; manifest 1 MiB. Oversized or unexpected data blocks candidate processing rather than truncating. These are conservative engineering defaults, not launcher/production limits. The standalone bounded JSON/NBT codecs avoid needing the Forge runtime or a new dependency; stage 02 should review integration with Minecraft's NbtIo/Gson and cross-check real Forge types and fixtures. Structural validator is not a substitute for real Forge/game validation. Unclassified direct `utopia*` keys cause refusal rather than data loss.

## Detached storage contract

`PlayerDataStore(Path world)` explicitly opens/creates `utopia/players`, `utopia/backups`, and `foundation.lock`; **never call this on a live world in stage 01**. Single owner thread/process among cooperating writers. `load` caches immutable decoded snapshot, case lookup resolves existing spelling; `unload` clears cache. `create` requires explicit snapshot rev0 and absence of matching profile/backup; caller must prove this is a genuinely new profile (if all files were externally deleted, there is no durable registry yet). `save(expected,next)` enforces exact next revision, same name, hash of current disk state, preserves the previous generation as `backups/<name>/<revision>-<sha256>.json` before publishing. No overwrite of divergent backups; no fallback to arbitrary backup on malformed/missing primary. Backup retention is intentionally unbounded in this detached prototype until stage 02 recovery references and retention policy are known. Not a multi-file transaction manager. External editors/writers during open are unsupported. Basic nofollow/realpath checks protect against static symlink paths and collisions; not a defense against a malicious OS user racing filesystem changes. The launcher must authenticate and prevent direct unauthorized access; no auth added here.

Temp + `FileChannel.force(true)` + same-directory `ATOMIC_MOVE` only. No fallback copy. Directory force is best-effort; `WriteResult.directorySynced=false` means publication visible but power-loss durability uncertain. Do not replay as rollback. On Windows this may occur normally. Before the move a failure leaves cached old state and old primary; a successfully written backup can remain. No automatic backup restore, quarantine moves, WAL, data activation or profile deletion. OS/process crash tests and real failure/recovery across multiple stores are later work.

## Read-only candidate migration scan

`MigrationDryRun --server-stopped WORLD mapping.tsv` never instantiates PlayerDataStore, never creates files in the world, never selects a default name or writes migrated state. The flag is an operator assertion, NOT process detection. Use a complete stopped-server COPY. Manifest TSV: canonical lower-case UUID, tab, verified exact nickname, tab, provenance string (e.g. launcher export verified). No header except `#` comment. No credentials. All initialized wallets, offline contacts, safe and antenna owners must map unambiguously. Missing UUID file, orphan `.dat_old`, missing market receipt, corrupt NBT or JSON, collision, existing target state are blockers. Market digest/mirror must both match; resolved prepared record is evaluated according to current token/prior rule, never modified. Prepared safe/antenna stores block until normal original-version recovery on a COPY. No market ledger business-rule revalidation, no authoritative migration approval. It does not walk region chunks, player inventory owner refs, all SavedData or external mods. AFP-deleted playerdata with stale market marker is detected as mismatch. Report prints IDs and errors only (no full journal or inventory).

Exit 0 = candidate checks passed for covered fields, 1 = blocker, 2 = usage. Even exit 0 does not authorize applying migration or deploying 0.5.6. Migration dry-run is read-only and repeatable. Actual migration, activation marker, WAL, durable receipt, rename, admin commands, retention, full crash testing and end-to-end migration remain unimplemented.
