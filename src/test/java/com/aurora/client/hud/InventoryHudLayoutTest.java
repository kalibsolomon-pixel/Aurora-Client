package com.aurora.client.hud;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.FeatureCatalog;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit and source-contract coverage for the Inventory HUD module.
 */
class InventoryHudLayoutTest {

    @Test
    void fixedGridDimensionsIncludeOptionalHotbarGap() {
        assertEquals(162, InventoryHudLayout.gridWidth(false, 0));
        assertEquals(54, InventoryHudLayout.gridHeight(false, 0, false));
        assertEquals(162, InventoryHudLayout.gridWidth(false, 27));
        assertEquals(76, InventoryHudLayout.gridHeight(false, 27, true));
    }

    @Test
    void compactDimensionsShrinkToOccupiedItems() {
        // Empty keeps a single 1x1 cell so the HUD editor frame stays visible and draggable.
        assertEquals(1, InventoryHudLayout.compactCols(0));
        assertEquals(1, InventoryHudLayout.compactRows(0));
        assertEquals(18, InventoryHudLayout.gridWidth(true, 0));
        assertEquals(18, InventoryHudLayout.gridHeight(true, 0, false));

        // 5 items -> single row of 5
        assertEquals(5, InventoryHudLayout.compactCols(5));
        assertEquals(1, InventoryHudLayout.compactRows(5));
        assertEquals(90, InventoryHudLayout.gridWidth(true, 5));
        assertEquals(18, InventoryHudLayout.gridHeight(true, 5, false));

        // 10 items -> 9 cols x 2 rows
        assertEquals(9, InventoryHudLayout.compactCols(10));
        assertEquals(2, InventoryHudLayout.compactRows(10));
        assertEquals(162, InventoryHudLayout.gridWidth(true, 10));
        assertEquals(36, InventoryHudLayout.gridHeight(true, 10, false));

        // 36 items -> 9 cols x 4 rows (no hotbar gap in compact packing)
        assertEquals(9, InventoryHudLayout.compactCols(36));
        assertEquals(4, InventoryHudLayout.compactRows(36));
        assertEquals(72, InventoryHudLayout.gridHeight(true, 36, true));
    }

    @Test
    void inventorySlotIndexMapsMainThenHotbar() {
        assertEquals(27, InventoryHudLayout.slotCount(false));
        assertEquals(36, InventoryHudLayout.slotCount(true));

        // Display 0..26 -> Inventory 9..35
        assertEquals(9, InventoryHudLayout.inventorySlotAt(0));
        assertEquals(18, InventoryHudLayout.inventorySlotAt(9));
        assertEquals(35, InventoryHudLayout.inventorySlotAt(26));

        // Display 27..35 -> Hotbar 0..8
        assertEquals(0, InventoryHudLayout.inventorySlotAt(27));
        assertEquals(8, InventoryHudLayout.inventorySlotAt(35));

        assertThrows(IllegalArgumentException.class, () -> InventoryHudLayout.inventorySlotAt(-1));
        assertThrows(IllegalArgumentException.class, () -> InventoryHudLayout.inventorySlotAt(36));
    }

    @Test
    void onlyFixedSlotsLeaveAGapBeforeTheHotbar() {
        assertEquals(0, InventoryHudLayout.slotX(0));
        assertEquals(0, InventoryHudLayout.fixedSlotY(0));
        assertEquals(4 * 18, InventoryHudLayout.slotX(13));
        assertEquals(18, InventoryHudLayout.fixedSlotY(13));
        assertEquals(0, InventoryHudLayout.slotX(27));
        assertEquals(54 + 4, InventoryHudLayout.fixedSlotY(27));
        assertEquals(54, InventoryHudLayout.compactSlotY(27));
    }

    @Test
    void defaultsAndCatalogAreOffAndVanillaInformation() {
        AuroraConfig cfg = new AuroraConfig();
        assertFalse(cfg.inventoryHudEnabled);
        assertEquals(AuroraConfig.HudBackground.SOLID, cfg.inventoryHudBgMode);
        assertEquals(0x80000000, cfg.inventoryHudBgColor);
        assertTrue(cfg.inventoryHudShowCounts);
        assertFalse(cfg.inventoryHudShowHotbar);
        assertFalse(cfg.inventoryHudCompact);
        assertFalse(cfg.inventoryHudHideWhenEmpty);

        FeatureCatalog.Feature feature = FeatureCatalog.require("inventory_hud");
        assertEquals(FeatureCatalog.Tab.MODULES, feature.tab());
        assertEquals(FeatureCatalog.FairPlay.VANILLA_INFORMATION, feature.fairPlay());
        assertTrue(feature.offByDefault().contains("inventoryHudEnabled"));
    }

    @Test
    void everyMinecraftAdapterRegistersInventoryModule() throws Exception {
        for (String adapter : List.of("adapters/minecraft-1.21.11", "adapters/minecraft-26.1", "adapters/minecraft-26.2", "adapters/minecraft-26.3", "adapters/minecraft-26.4")) {
            String src = Files.readString(SourceTree.resolve(
                    adapter + "/src/client/java/com/aurora/client/AuroraClient.java"));
            assertTrue(src.contains("new InventoryModule()"),
                    adapter + " must register InventoryModule in HudModuleManager");
        }
    }
}
