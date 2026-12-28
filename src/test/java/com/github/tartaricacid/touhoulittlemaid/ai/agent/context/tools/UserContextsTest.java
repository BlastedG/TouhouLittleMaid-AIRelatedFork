package com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools;

import com.github.tartaricacid.touhoulittlemaid.ai.agent.context.tools.UserContexts.InventoryEntry;
import com.github.tartaricacid.touhoulittlemaid.config.subconfig.UserInventoryContextMode;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UserContextsTest {
    @Test
    public void contextModeFlagsMatchSpecification() {
        assertFalse(UserInventoryContextMode.NONE.includesBasicEquipment());
        assertFalse(UserInventoryContextMode.NONE.includesFullInventory());

        assertTrue(UserInventoryContextMode.BASIC.includesBasicEquipment());
        assertFalse(UserInventoryContextMode.BASIC.includesFullInventory());

        assertTrue(UserInventoryContextMode.FULL.includesBasicEquipment());
        assertTrue(UserInventoryContextMode.FULL.includesFullInventory());
    }

    @Test
    public void emptyOrAllNullSlotsReturnEmpty() {
        assertEquals("Empty", UserContexts.formatInventorySummary(Collections.emptyList(), 0));
        assertEquals("Empty", UserContexts.formatInventorySummary(Arrays.asList(null, null, null), 1));
    }

    @Test
    public void selectedSlotOnlyItemReturnsEmpty() {
        List<InventoryEntry> slots = Arrays.asList(
                null,
                new InventoryEntry("Diamond Sword", 1),
                null
        );
        assertEquals("Empty", UserContexts.formatInventorySummary(slots, 1));
    }

    @Test
    public void aggregatesStacksInOrderWhileExcludingSelectedSlot() {
        List<InventoryEntry> slots = Arrays.asList(
                new InventoryEntry("Torch", 16),
                new InventoryEntry("Apple", 4),
                new InventoryEntry("Torch", 32),
                new InventoryEntry("Cobblestone", 64),
                new InventoryEntry("Apple", 2)
        );
        // Selected slot 1 ("Apple", 4) is excluded from the sum; remaining Apples are first seen at slot 4
        assertEquals(
                "Torchx48, Cobblestonex64, Applex2",
                UserContexts.formatInventorySummary(slots, 1)
        );
    }

    @Test
    public void outOfRangeSelectedSlotDoesNotThrowAndIncludesAllValidEntries() {
        List<InventoryEntry> slots = List.of(
                new InventoryEntry("Bread", 3),
                new InventoryEntry("Oak Planks", 12)
        );
        assertEquals("Breadx3, Oak Planksx12", UserContexts.formatInventorySummary(slots, -1));
        assertEquals("Breadx3, Oak Planksx12", UserContexts.formatInventorySummary(slots, 99));
    }

    @Test
    public void blankNamesAndNonPositiveCountsAreIgnored() {
        List<InventoryEntry> slots = Arrays.asList(
                new InventoryEntry("", 5),
                new InventoryEntry("   ", 2),
                new InventoryEntry("Iron Ingot", 0),
                new InventoryEntry("Gold Ingot", -3),
                new InventoryEntry("Emerald", 7)
        );
        assertEquals("Emeraldx7", UserContexts.formatInventorySummary(slots, -1));
    }

    @Test
    public void longInventoryOutputIsAbbreviatedToMaxLength() {
        List<InventoryEntry> slots = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            slots.add(new InventoryEntry("VeryLongCustomNamedItemNumber" + i, i + 1));
        }
        String summary = UserContexts.formatInventorySummary(slots, -1);
        assertTrue(summary.length() <= UserContexts.MAX_USER_INVENTORY_LENGTH);
        assertTrue(summary.endsWith("..."));
    }
}
