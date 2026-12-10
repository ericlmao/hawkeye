package gg.moonrise.hawkeye.core.service.importer.mapping.block;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

public class ServerBlockStatesTest {

    private final ServerBlockStates states = new ServerBlockStates();

    @BeforeEach
    public void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    public void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    public void aStateTheServerRejectsIsKept() {
        assertEquals("minecraft:no_such_block[x=1]", states.normalize("minecraft:no_such_block[x=1]"));
    }
}
