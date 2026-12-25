package com.xeraphire.autominer;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import necesse.inventory.InventoryItem;
import necesse.level.maps.levelData.settlementData.ServerSettlementData;
import necesse.level.maps.levelData.settlementData.SettlementInventory;
import necesse.level.maps.levelData.settlementData.SettlementWorkstation;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationLevelObject;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationRecipe;

/**
 * How much a settlement holds of each item with a "do until" recipe: its storage plus items waiting in workstations,
 * like the vanilla count. All miners of a settlement share one count, as each miner scanning everything for itself costs
 * miners x (chests + miners). Between counts, miners add what they make. Only used on the server thread.
 */
final class SettlementStock {
    public static int recountMs = 1000;
    private static final Map<ServerSettlementData, SettlementStock> STOCKS = new WeakHashMap<>();

    // Has a key for exactly the items that are being counted. Not a fastutil map: the public game build has no fastutil
    private final Map<Integer, Integer> amounts = new HashMap<>();
    private long countedAt;

    private SettlementStock() {
    }

    static SettlementStock of(ServerSettlementData data) {
        return STOCKS.computeIfAbsent(data, key -> new SettlementStock());
    }

    /** Counts again if the last count is old, or didn't include this item because its recipe is new. */
    void recountIfOld(ServerSettlementData data, long now, int itemID) {
        if (!this.amounts.containsKey(itemID) || now - this.countedAt >= recountMs || now < this.countedAt) {
            this.countedAt = now;
            this.recount(data, itemID);
        }
    }

    int getAmount(int itemID) {
        // An item that hasn't been counted yet must not look like it has run out
        return this.amounts.getOrDefault(itemID, Integer.MAX_VALUE);
    }

    void add(int itemID, int amount) {
        this.amounts.computeIfPresent(itemID, (id, current) -> current + amount);
    }

    private void recount(ServerSettlementData data, int requestedItemID) {
        this.amounts.clear();
        this.amounts.put(requestedItemID, 0);
        for (SettlementWorkstation workstation : data.storageManager.getWorkstations()) {
            for (SettlementWorkstationRecipe recipe : workstation.recipes) {
                if (recipe.mode == SettlementWorkstationRecipe.Mode.DO_UNTIL) {
                    this.amounts.put(recipe.recipe.resultItem.item.getID(), 0);
                }
            }
        }
        Map<Integer, Integer> stored = new HashMap<>();
        Map<Integer, Integer> planned = new HashMap<>();
        for (SettlementInventory storage : data.storageManager.getStorage()) {
            // The planned contents include what settlers are carrying here, but the game only updates them every 10
            // seconds and hasn't any before its first settlement job tick. Trust whichever is larger
            this.countItems(storage, false, stored);
            this.countItems(storage, true, planned);
            planned.forEach((itemID, amount) -> stored.merge(itemID, amount, Math::max));
            stored.forEach(this::add);
            stored.clear();
            planned.clear();
        }
        for (SettlementWorkstation workstation : data.storageManager.getWorkstations()) {
            SettlementWorkstationLevelObject workstationObject = workstation.getWorkstationObject();
            if (workstationObject == null) {
                continue;
            }
            for (InventoryItem item : workstationObject.getCurrentAndFutureProcessingOutputs()) {
                if (item != null) {
                    this.add(item.item.getID(), item.getAmount());
                }
            }
        }
    }

    private void countItems(SettlementInventory storage, boolean planned, Map<Integer, Integer> found) {
        // The planned contents are only reachable through this filter; matching nothing makes it visit every item
        storage.getItemCount(item -> {
            int itemID = item.item.getID();
            if (this.amounts.containsKey(itemID)) {
                found.merge(itemID, item.getAmount(), Integer::sum);
            }
            return false;
        }, Integer.MAX_VALUE, planned);
    }
}
