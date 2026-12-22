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
- Imported CoreProtect history has no contents with a break. It writes them as withdrawals next to it, which is why
  an item event with no container standing belongs to the one that went last when its contents are unknown.
- `ItemBlocks` is asked on a query thread. `Material#createBlockData().createBlockState()` makes a detached state
  without touching a world.

## Known limits

- A killed server (`kill -9`, a crash) can lose about the last second of flags, or the world changes since its last
  save. Neither the world files nor the database can be written in one transaction with the other.
- Hopper logging (off by default) records what a hopper tried to move, not what arrived.
- A minecart, boat or donkey is found again only at the block where it was opened.
- A rollback that removes a container removes what others put in it.

## MockBukkit

- A container block's own inventory answers the world spawn as its location and does not implement
  `getHolder(boolean)`. Open `HeldInventories.of(container)` for a player instead, and put the spawn at the block when
  the code under test asks the block's own inventory where it is.
- `setBlockData` keeps the old block state object, so a block that turns from air into a chest holds nothing there.
