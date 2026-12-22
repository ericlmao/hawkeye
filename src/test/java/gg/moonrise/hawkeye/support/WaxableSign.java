package gg.moonrise.hawkeye.support;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.jetbrains.annotations.NotNull;
import org.mockbukkit.mockbukkit.block.BlockMock;
import org.mockbukkit.mockbukkit.block.state.SignStateMock;

/** A sign that can be waxed, which MockBukkit's own does not implement: without it no broken sign can be read. */
public final class WaxableSign extends SignStateMock {

    private boolean waxed;

    private WaxableSign(@NotNull Block block) {
        super(block);
    }

    private WaxableSign(@NotNull WaxableSign sign) {
        super(sign);
        waxed = sign.waxed;
    }

    /**
     * Sets a blank sign.
     *
     * @param block    where
     * @param material a sign
     * @return the block
     */
    public static @NotNull Block at(@NotNull Block block, @NotNull Material material) {
        block.setType(material);
        ((BlockMock) block).setState(new WaxableSign(block));
        return block;
    }

    @Override
    public boolean isWaxed() {
        return waxed;
    }

    @Override
    public void setWaxed(boolean waxed) {
        this.waxed = waxed;
    }

    @Override
    public @NotNull WaxableSign getSnapshot() {
        return new WaxableSign(this);
    }

    @Override
    public @NotNull WaxableSign copy() {
        return new WaxableSign(this);
    }
}
