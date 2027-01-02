# Rollbacks

Facts behind `core.service.rollback`. The rules themselves are in [architecture.md](../architecture.md#rollbacks).

## Items

- Whole events only (2026-12-22): an item event is applied in full or left unflagged and reported. Splitting one
  would need a remainder column, and a half-applied event is wrong under either flag.
- A net change of zero still has its own `AdjustItems`, because its events have to be flagged by something.
- A test of a rollback that moves items checks three things: the count in the container, the flags, and that running
  the same command again changes nothing.
- Container events are stored at the left half of a double chest; the contents recorded with a break are the broken
  half's own 27 slots. `BlockInventories.empty`/`fill` work on the half, `ItemStore` on the whole chest.
- Imported CoreProtect history has no contents with a break, except a shulker box's. For other containers CoreProtect
  wrote withdrawals next to the break, which is why a withdrawal within a second of a break without contents belongs
  to the container that broke.
- Hand-picked sequences stopped finding mistakes long before random ones did (2026-12-22). A throwaway model that
  places, breaks, fills, rolls back and undoes at random on MockBukkit blocks, and compares the items with what they
  must be, found six more within minutes. Compare in this order: only the player's own events, then others touching
  other kinds of items, then a repeat and an undo right after a rollback. `support.ChestWorld` joins chests for it.
- The model has to move items between the halves of a double chest as players do. `addItem` fills the left half first,
  so without that it never met a deposit recorded at one half and broken with the other.
- What someone took out of a container that was itself replaced later is nowhere to take back. Its deposit is flagged
  without a place in the reply, and an undo leaves it out, or the items would exist twice.
- One operation can touch both halves of a double chest, and `ItemStore` sees both as one inventory: what it just put
  into the one half must not count as what is missing from the other. `RunState` remembers it for the run.
- Several containers can have stood in one place. Before items of one kind are summed, ask which container each event
  belongs to and what that one held: a sum over all of them takes a missing deposit from someone else's contents, or
  returns a withdrawal whose deposit is gone. `ContainerSwap.Span` compares event ids, which follow time at one
  position; between two positions the writer orders a second's events by place, not by time (`containsElsewhere`).
- A rollback leaves no event. After break, rollback, undo and another break there are two unflagged breaks of one
  barrel, and only their equal type and contents tell that it is one.
- Whatever a run leaves open must be safe to run again. The next run sees neither what this one put where nor what is
  already flagged, so an event whose items are known to be gone is settled instead.
- Bukkit's double chest inventory has the location of its left side only. Anything that looks up a chest by location
  has to ask for `getRightSide()` as well. The inspector asks for both halves (`InspectorService.transactions`) and
  finds the other one from the clicked block's data alone (`DoubleChests.otherHalf`), because it can be in a chunk
  that is not loaded or in another Folia region.
- Setting a block of the same type keeps its block entity on Paper, with the name, lock and text it had. `WorldWriter`
  sets air first when a container or sign is to be a different one of the same type.
- Looking into one slot of a chest nobody has opened generates its loot; `getContents()` does not. Setting another
  block over such a chest drops the loot on Paper 26.3, so `BlockInventories.empty` clears it first, and
  `WorldWriter` reads the block's data before that. MockBukkit has no loot tables: `scripts/smoke/worldedit.txt`,
  section 10.
- `ItemBlocks` is asked on a query thread. `Material#createBlockData().createBlockState()` makes a detached state
  without touching a world.

## Block data

- Checked 2026-12-22 with `scripts/smoke/block-data-rollback.txt` on Paper 1.21.1 build 133 and 26.3: `data modify
  storage ... set from block` finds nothing to change after the rollback, so the whole block entity is as it was.
  Folia has no `/data`; there the saved chunk (`region/r.0.0.mca`) held the same data.
- Test NBT differs by version: Minecraft 26 wants `messages` in every sign side it is given and a pot's sherds by
  side (`{front:...}`), 1.21.1 a list. A `setblock` with data the server cannot read only warns and drops it.
- Paper 26.3's `setBlockData(data, false)` drops a campfire's food at the block; 1.21.1 does not.
- `getState(false)` hands out the live block entity. `BlockState#copy()` is deep, so clear items on a copy.

## WorldEdit edits

- Checked 2026-12-22 with `scripts/smoke/worldedit.txt` on Paper 1.21.1 build 133 (WorldEdit 7.3.9, FastAsyncWorldEdit
  2.16.3) and 26.3 (WorldEdit 7.4.6, FastAsyncWorldEdit 2.16.3): every kind of block entity is as it was after `//set`
  and a rollback. On 26.3 an undecorated pot comes back with four explicit bricks as sherds, which is the same pot.
- A block item's `block_entity_data` is not enough. The server then applies the item's components, and a missing
  `custom_name`, `lock`, `container_loot`, `pot_decorations`, `bees` or `container` clears what the data had set.
- In FastAsyncWorldEdit's chunk arrays 0 means "not touched" in what is set and air in what is there. Setting a block
  replaces its block entity even when the state stays the same; plain WorldEdit keeps it, also when a chest turns.
- `FastAsyncWorldEdit-Core` on Maven Central has WorldEdit's API too, so one compile-only dependency serves both. Only
  `ChunkEdits` may use FastAsyncWorldEdit's classes: the others also run on plain WorldEdit.
- FastAsyncWorldEdit runs processors by `ProcessorScope`, and within one scope in the order they joined. Its limits
  join before `BEFORE_HISTORY` in the scope `READING_SET_BLOCKS`; a recorder that joins earlier records chunks a limit
  then refuses.
- FastAsyncWorldEdit holds the chunk's lock in `processSet` and `postProcess`, and the server thread takes the same
  lock to send the chunk. Waiting for the database there can hang the server. `processGet(chunkX, chunkZ)` runs before
  the lock is taken, and is the place to wait; but a mask that looks at neighbouring blocks gets there from inside
  `ChunkHolder.call`, with the lock of the chunk being set held.
- `processGet(chunkX, chunkZ)` also runs for chunks an edit only reads: `//copy` opens an `EditSession` and gets there on
  the player's command thread. `IBatchProcessor.flush()` runs on the thread that closes an edit, once the chunks it
  gathered are set and before the last fixes at chunk edges (`ParallelQueueExtent.commitBefore`, since 2.12.3; checked
  in the 2.11.2, 2.12.2 and 2.12.3 jars). An edit begun on the server thread, or with `queue.parallel-threads: 1`, has no
  such extent. A chunk is set only after `queue.target-size` of them were gathered, or at the end.
- A client's profile (2026-12-26, 26.3, 67 players) showed `//copy` parked in `EventQueue.awaitRoom` for 40 s of 120
  while the writer never slept and took no edit at all: hopper moves alone kept the queue over half full. Single events
  must never count for `EventQueue.crowded`.
- FastAsyncWorldEdit's masks clear the block number of what they refuse and leave its block entity data in the set.
  The server adapter loads that data into whatever block entity stands there, so `//gmask air` and a paste of a barrel
  over a barrel swap the contents (`scripts/smoke/worldedit.txt`, section 7).
- An edit can set one block in each of many chunks. Whatever is queued per chunk must grow with the blocks that
  change, or a database outage fills the memory while the queue looks nearly empty.
- Plain WorldEdit clears a container before it sets the same state on it and then reports that nothing changed.
- A region set over 524,288 blocks, three times, was recorded in full on 1.21.1 and 26.3 (2026-12-22), also with a
  `queue-capacity` of 100,000; count the rows, since setting a block that is already there is no event.
- FastAsyncWorldEdit sets an extent put in front of the world aside unless its class is in its `allowed-plugins`; a
  processor is always taken. With `fast-placement: false` it has no processors, so nothing is recorded (warned once).
- Send WorldEdit commands from a console with `execute run //set ...` written as `execute run /set ...`: Minecraft 26
  strips one leading slash from a console line, 1.21.1 does not.

## Known limits

- Dyeing, waxing or applying glow ink to a sign is not an event of its own. The style comes back with a broken sign,
  not by rolling back the dye.
- Blocks removed without an event (rails and redstone that lose their support) are recorded after they are gone,
  without data.
- A killed server (`kill -9`, a crash) can lose about the last second of flags, or the world changes since its last
  save. Neither the world files nor the database can be written in one transaction with the other.
- A custom name on a placed head is not recorded. `Skull#customName` exists only since about 1.21.8.
- Hopper logging (off by default) counts what the destination takes ([architecture](architecture.md)).
- A minecart, boat or donkey is found again only at the block where it was opened.
- A rollback that removes a container removes what others put in it. An undo brings that back.
- What others had put into a container that the player both placed and broke comes back only when a container stood
  there before the player's. Otherwise nothing holds it: roll back the break alone to get it.
- Item events are summed per position. When a single chest became half of a double chest between a deposit and a
  withdrawal, they are stored at different halves: the first run reports the deposit as missing, a second one takes it.
- When a double chest was broken and rebuilt half by half with items moved between the halves in the meantime, a
  rollback or undo can leave some of the player's own items in it.
- Chunks are changed one after the other. When a double chest across a chunk border loses the half in the first chunk,
  what does not fit into the 27 slots of the other half drops there.
- A chest that comes back without the other half of its double chest keeps the look of a half until a neighbouring
  block changes.
- What a run put into one half of a double chest is remembered only while it runs. A server that stops between the two
  halves, or between a returned half and an item change at the other one, can take the returned items for the missing
  ones when the command is run again.
- A container that was rolled back, changed and broken again counts as another one, so its unchanged part comes back
  twice when both breaks are rolled back after an undo. Someone else's container of the same type that broke with
  exactly the same items in the same slots counts as the first one, so its items do not come back.
- Between the halves of a double chest the events of one second have no known order. A deposit that is missing and
  happened in the same second as the break of the other half stays open, and a second run takes it from there.
- What a player moves in an open container in the tick a FastAsyncWorldEdit edit replaces its contents can be recorded
  for both.
- What hoppers and droppers move is stored as sums (`logging.hopper-merge-seconds`, `MoveMerger`): one withdrawal and
  one deposit for up to a slot's worth moved within a minute. The sums of the containers of one hopper line carry one
  stamp, that of the line's last move, and `t:` is an id range: it takes a line's sums whole or not at all, so a line
  goes back to one moment, up to a minute before the limit, at either end of a time range. A sum that cannot be made
  whole stays as it is, all of it (a container short of one item or of the room for one; the reply counts the sum),
  while the line's other containers are set back: up to a slot where it was one item before. A transfer whose two ends
  were parted in the queue (the writer emptied it between the two offers, or another thread's event came between them on
  Folia) is two sums, in step only while another sum joins their blocks. An edit is stamped before it is queued
  (FastAsyncWorldEdit copies the chunk in between), and a line with a move during that copy is written just in front of
  the edit's break when that break is what releases it. Rolled back together with the edit, up to a slot of a sum can
  still stay in the container the break recorded: when a move went into that container after its contents were read,
  when a sum of the line began during the copy, or when the line left before the writer took the break (by age, a full
  slot or `MoveMerger.MAX_HELD`; by another event at or beside one of its blocks that was stamped after the edit and
  queued in front of its break, such as a player's transaction or the break of another chunk of the same edit, which
  FastAsyncWorldEdit copies in parallel; or by a flush when the move falls into a later second than the edit's stamp).
- An entity that was placed and later destroyed comes back when both are rolled back.
- Contents that drop because a rollback leaves no container for them lie at the block until someone takes them or they
  despawn. An undo takes away only what still lies there and has not merged into another stack.
- An undo returns the container as the rollback found it. When someone rolled back, emptied the container and undid the
  rollback, running it again returns the recorded items again; so does applying a preview made before that.
- Events dropped from a full write queue are gone: a rollback runs without them. `/hawkeye status` counts them.
- A spool file that can never be written holds every rollback back until it is written or taken out of `spool/`.
- Flags wait for the database. When it cannot be reached while the server stops in the middle of a rollback, they are
  lost, and the log says that the same command would change those places a second time.
- A click in a jukebox or on a shelf in the very tick a rollback changes it can be recorded with the wrong amount.
- With `logging.worldedit` off, nothing settles what a viewer did before an edit replaces an open container: what
  was in it is recorded as taken by the viewer.
- `/hawkeye restore` with a query puts recorded items back even when someone took them since; `/hawkeye undo` does not.

- A preview shows block states only. A sign or head that a cancelled preview covered comes back without its text or
  owner until the client receives the chunk again.

## What the reads and the work of one place cost

- An operation counts its events, then reads them (`RollbackReader`): the count is what `max-events` is checked with and
  what the player is told, before anything is held in memory. Reading first would make a refused request read up to
  2,000,000 events for nothing.
- The count can be wrong by the time of the read (fixed 2026-12-30). Another server's spool or an import adds events, so
  `max-events` is checked again with what is read, before anything is planned or changed. The read ends with the segment
  that passes the limit (`FoundRows`), over all zones together, since an import can add any number; the reply then
  counts anew. Duplicates are only looked for once the limit is passed and a segment was read, so a normal rollback pays
  nothing: a read of the hot table returns an event once, since the chunk columns of an area do not overlap and what
  follows the first page by id is older than it. Until 2026-12-30 the refusal of a large area still sent a statement for
  every chunk column that was left. And a count that meets a segment a purge is just replacing misses what the purge
  keeps, while the read finds it (`SegmentReader.readAll`): a count of 0 only ends the operation when no segment was
  stored since it began.
- Sorting what was read by comparing ids waits for memory twice a comparison: 145,000 rows in no order took 60 ms, by
  the bytes of the id 8 ms, and 2,005,000 took 1,415 and 247 ms (one JVM, 2027-01-02). Rows in long runs are faster
  merged (5 against 7 ms with the check for it), so `FoundRows.scattered` looks first. Both keep equal ids in their
  order, so of an event that is found twice the row that was read first stays.
- Applying a preview checks `max-events` too, against the previewed events that are left (until 2026-12-30 a lower limit
  after a reload did not count for it). An undo has no limit: it can only touch what an operation was allowed to change.
- `network.zones` are read at the start of the server only (`HawkeyeConfig.retainTopology`). A test that writes them and
  reloads runs without zones; `LookupFixtures.loadWith` writes the file first.
- The changes of one position are one step on its thread and cannot be split, because its events share what the
  container holds. So their work must grow with the number of events: ids in sets, items counted once for all events
  (`RunState.Reach`), and history walked through in order.
- It must grow with the number of containers too: 1,000 chests broken at one place are 27,000 stacks, of which 27 fit.
  What has no room is taken off the arrivals in one go (`RunState.dropped`), counted per kind by a copy with the amount
  one, and arrivals with nothing left are forgotten, so no later change asks more of them than the container has slots.
  Measured on the item classes of Paper 1.21.1: 3.3 s with one kind and 65 s with 27,000 kinds before, 0.06 and 0.1 s
  now. `isSimilar` costs 60 to 100 ns there. Dropping 27,000 item entities stays a cost of that tick.
- `ItemStack#hashCode` covers the components on Paper (read in 1.21.1 and 26.3) and agrees with `isSimilar` for equal
  amounts, so `asOne()` is a good map key. MockBukkit's covers type, damage, lore and enchantments only: named items are
  equal or not as they should be, but share one hash, and a benchmark with them measures that.

## Chunks that are not loaded

- `Block#getType` in a chunk that is not loaded makes the server thread wait for the disk. On Paper 26.4.1 that was 286
  of 457 profiler samples of a rollback of 10,388 blocks. `ChunkApplier` asks for the chunk with `getChunkAtAsync`
  first. Median of three runs: 18.4 s to 15.7 s, and the 95th percentile of a tick from 141 ms to 30 ms. What is left
  of the time is one chunk per worker and tick.
- Read in the bytecode of Paper 26.4.1 and Folia 1.21.4 and 26.3: `getChunkAtAsync` and `isChunkLoaded` may be called
  from any region (the server hands the load to the region of the chunk), and the entities of a chunk are read before
  the load ends, so a rollback finds the ones it has to remove. The load's ticket is gone when it ends. The chunk then
  stays for `delay-chunk-unloads-by` (10 s by default), so with 0 there the change can still have to wait for it.
- A chunk whose load ends later is changed in a task of its own (`ChunkApplier.resume`), a tick after the load: the load
  may end in the middle of other work of the server. One that is loaded by then, or was from the start, is changed at
  once. No region waits for the disk, and the operation takes longer: on Folia 26.3 a rollback of 2,893 blocks took a
  median of 5.1 s after this and the other pacing changes and 4.3 s before (three runs each).
- The chunk to load ahead is asked for by the task that finishes a chunk, not by the worker's next task a tick later
  (`Job.next`). On Folia 26.3 a rollback of 5,000 cold positions with four workers (2,893 blocks and 170 entities, the
  same in all 14 runs) went from a median of 9.4 s to 6.0 s, faster in seven of seven pairs (2026-12-29); the region's
  TPS afterwards was 19.1 and 19.3. A worker still waits for one chunk and has one more loaded at most. Only that task
  may ask: the thread that starts an operation and the one that ends a load may be in the middle of other work, so
  the next chunk's own task asks after those. Nothing is gained where the chunks are loaded already, and one chunk per
  worker and tick stays the limit.
- The 20 ms of a tick (`ChunkApplier.TICK_NANOS`) are divided by the workers that are left, not by the ones the operation
  started with. With `concurrent-chunks: 64` on Folia 26.3 three runs took 2.7, 5.9 and 5.5 s, against 3.3, 2.6 and
  2.8 s before there was a time limit. In the slow ones every chunk was taken after 2 s, and at 4 s one or two of 236
  were left: each could use 0.3 ms of a tick, whatever the others no longer used. Those figures are from before the
  time was divided anew; no live run with it is recorded here yet. The price is that the region of the last chunk is
  held up for up to 20 ms a tick, as with `concurrent-chunks: 1`, where it was 0.3 ms.
- Divide when a task is queued (`Job.share`), never when it runs. A worker with a task in the same tick is still counted
  then, so the parts add up to 20 ms at most. Divided in the tick, the first of 64 tasks that end their chunks would get
  a 64th and the last one everything: 20 ms times 1 + 1/2 + ... + 1/64, 95 ms. A worker that waits for a chunk to load
  counts too, so one slow load leaves its part unused. Regions tick on their own on Folia and a worker can go on in
  another region at once, so 20 ms is a target there, not a bound.
- A plan can hold a million changes for a world that is gone, chunk after chunk. The region that ran into the first of
  them used to list them all in one tick, and to describe each although a report shows five places. `Job.passOver` goes
  on with them on a thread of the JVM's own, never on `Hawkeye-Query`: that refuses work when it is full, and a silent
  database can hold up all its threads. For a million changes in one chunk the list took 45 ms and 107 MiB, now
  8 ms and nothing worth counting (2026-12-30). Chunks of worlds that are there keep their pace.
- `ChestHalves` looks at the chunk beside the one it changes, loaded or not, and that is safe on Folia. A region also
  owns the chunks around those it ticks, in the bytecode of 1.21.4 and 26.3 (`ThreadedRegionizer`) at least eight to
  each side, so the neighbour of a chunk a region changes is
  always its own. Were it not, Folia's thread check would throw and the place be reported as failed. MockBukkit does not
  implement `isOwnedByCurrentRegion(World, int, int)`, so a test cannot ask it for a loaded chunk.
- A few waits remain on purpose: the other half of a double chest across a chunk border (`ChestHalves`), and the
  server's own look for comparators beside a container whose contents change.

## MockBukkit

- Blocks can be set and read in chunks that `World#isChunkLoaded` calls unloaded. Previews skip such chunks: call
  `loadChunk` first. `Player#isChunkSent` is not implemented, so previews ask for loaded chunks instead.
- `Sign#isWaxed`, `BlockData#getPlacementMaterial`, `BlockState#copy` and `Skull#getNoteBlockSound` are not
  implemented (4.122 and 4.134). Set signs with `support.WaxableSign`; test block data on a real server.
- A container block's own inventory answers the world spawn as its location and does not implement
  `getHolder(boolean)`. Open `HeldInventories.of(container)` for a player instead, and put the spawn at the block when
  the code under test asks the block's own inventory where it is.
- `setBlockData` keeps the old block state object, so a block that turns from air into a chest holds nothing there.
- It joins no double chests. `support.ChestWorld` does, for chests that face north.
