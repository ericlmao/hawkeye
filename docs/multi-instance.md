# Multi-instance setup and CoreProtect cutover

## Choose the scope first

A scope combines events at the same world name and block into one history. Give every running process
its own stable `server.name`, plugin folder and clock synchronized to UTC. Use the same home database
and table prefix for every member of a scope. MySQL, MariaDB and PostgreSQL support shared writes.

| Example group | Instances | Recommended setup |
|---|---:|---|
| Survival | 9 | One `survival` scope if positions identify the same blocks across instances. Define separate ownership rectangles for the overworld and Nether. |
| Spawns | 2 | Separate scopes for independent maps. One scope for replicas of the same files. |
| End | 1 | Its own scope for an independent database history, or a whole-world zone if present in the shared history. |
| Other spawn services | 2 | Separate scopes unless they share the same logical blocks. |
| Events | 1 | Separate scope for an independent world. |

An identical seed does not prove shared ownership. Two independent worlds both named `world` at the
same coordinates need distinct scopes and distinguishable source history. CoreProtect's shared world
dictionary cannot recover a missing per-row server ID. For one shared prefix covering several world
names, use one scope and map each world to the appropriate server or servers.

## Direct coordinate clicks

[Sunny's CoreProtect fork](https://github.com/Sunny-SMP/CoreProtect/blob/sunny/SUNNY.md) delegates
the transfer to an existing command. Install the router on every backend or the proxy and give staff
its permission. Add this to Hawkeye's `config.yml` on every server and run `/he reload`.

```yaml
lookup:
  teleport-command: 'tppos {x} {y} {z} {world}'
```

The block at `60000 64 -40000` produces one player click, `/tppos 60000.5 64 -39999.5 world`.
Hawkeye never loads the destination world, dispatches as console or tries a local teleport first.
An optional leading slash is accepted. The command replaces clicks nested in either location template.
A blank command preserves both message templates. Manual `/he tp` remains local.

Use `{server}` if the router needs an explicit destination, for example
`tppos {server} {x} {y} {z} {world}` **only if that is its syntax**. With no known owner that form
has no click. Coordinate-only routing can still work. A substituted world must be a single argument
made of letters, digits or `_.:/-`. Use a distinct world name or an explicit server argument wherever
coordinates alone are ambiguous. Staff need `hawkeye.teleport` to receive configured clicks. The router
must authorize the player again when the command runs.

## Assign positions to servers

The following example splits two worlds at X = 0. Replace the sample boundaries with the router's
actual **block** boundaries. The Nether has its own coordinate system. Include every owned world.
Copy the same `network.zones` to all servers, including any issuing jobs from outside the scope.
Set the name separately on each instance. Restart after changing the server or network sections.

```yaml
server:
  name: zone1
  world-scope: survival
network:
  zones:
    - {scope: survival, server: zone1, world: world, max-x: -1}
    - {scope: survival, server: zone2, world: world, min-x: 0}
    - {scope: survival, server: zone1, world: world_nether, max-x: -1}
    - {scope: survival, server: zone2, world: world_nether, min-x: 0}
    - {scope: survival, server: end, world: world_the_end}
```

- `min-x`, `max-x`, `min-z`, `max-z` are inclusive. Omitted edges extend to the storage limit.
  Rectangles in one world and scope must be disjoint. Several may belong to a single server.
- The map resolves old and new events at read time. The displayed `<server>` is the owner. For an
  unassigned imported location it is the scope. A private import node still numbers the events and
  identifies their original items for `[give]`. Never rename that database row.
- Without `s:`, lookups and inspection read the whole local scope. `s:zone2` reads zone2's assigned
  positions, including old imports. `s:#network` reads every shard, including unassigned rows.
  Explicit server filters require `hawkeye.network`. Allow up to 30 seconds for new registrations.
- Local rollback, preview, restore and undo operate on the instance's own zones. Unassigned positions
  remain searchable and cannot be rolled back in a zoned scope. A network job checks the receiving
  server's ownership rules before applying. A mismatch fails the job. Inspect all job replies before
  retrying because another target may already have finished.
- Without zones, a shared scope means interchangeable replicas. Network jobs choose one selected
  replica per scope per database, preferring the issuer when eligible, then the latest heartbeat.
  For partitioned worlds configure ownership **before enabling rollbacks**.
- Redis is optional for wake-ups. Polling reads the durable job rows. Additional shards need read
  access for lookups and job-table writes for remote rollbacks. A purge without a world filter affects
  the entire home database. A world-filtered purge covers that world across its scope.

## Cut over safely

1. Back up both databases. Inventory CoreProtect prefixes, worlds, coordinates and owners. Keep the
   existing Hawkeye scope if history was already imported. Changing the scope creates a different
   checkpoint. Upgrading the plugin and adding a zone map needs no re-import.
2. Finish outstanding jobs. Update all instances together. Check `/he network` for the intended unique
   names. Never run two live writers with the same name. Keep zones in sync across all job issuers.
3. Run `/he import coreprotect [source]` once for a shared dataset from a member of its intended
   scope. The importer reads CoreProtect's data connection, not its teleport configuration. Copy the
   desired command separately. Use the same source and scope for every resume. Separate sources with
   identical first version timestamps and version strings share a fingerprint, so verify these before
   combining independent datasets into a single scope.
4. Stop and drain **all** CoreProtect writers for the final pass. Wait at least 120 seconds after the
   last source event on MySQL or ClickHouse. Rerun until no rows remain deferred. Avoid overlapping
   logging or late, out-of-order writes during cutover. Compare counts and sample blocks on both sides
   of each boundary. Check rolled-back markers, the Nether and remote-only worlds.
5. Verify `/he lookup u:Alex s:zone2` from another server. Click a known result with a staff account
   and check the backend and exact landing position. Test a disposable change and its restore in
   staging before using network rollback on live data. To revert the routing alone, clear
   `lookup.teleport-command` and reload. Drain jobs again before changing the ownership map.

## Audit coverage

| Path | Verified behaviour |
|---|---|
| Shared startup | 15 independent connection pools started against a fresh MariaDB database and again against PostgreSQL. Each run migrated once. All 15 writes survived, including 9 in one scope at identical coordinates and time. |
| Migration | Reader and import scenarios used SQLite, MariaDB, DuckDB and ClickHouse. Two Paper instances sharing MariaDB imported the same two-row SQLite dataset in sequence. The second added zero rows. |
| Player clicks | Two Paper 1.21.1 processes and two clients exercised a migrated row and a live remote command. A test alias received the centred player command without a local hop. |
| Rollback | With database polling, each Paper instance applied one of the two imported changes. Overlapping transactions on MariaDB preserved both flags on a shared archive segment. |
| Shards | Tests cover equal IDs across pages and victim matching, recovery by recorder after ownership changes, and healthy results when a registry is unavailable. |

These checks used fixtures. A production cutover still needs the real router, coordinate boundaries, permissions
and source data. The 15-client database check measures correctness at startup, not sustained gameplay load.
The two-server check used polling. Redis has separate tests: reconnection, failed
attempts and the Netty versions of the oldest and the newest supported server.
