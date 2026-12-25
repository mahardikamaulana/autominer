package com.xeraphire.autominer;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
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

    // Has a key for exactly the items that are being counted
    private final Int2IntOpenHashMap amounts = new Int2IntOpenHashMap();
    private long countedAt;

    private SettlementStock() {
        // An item that hasn't been counted yet must not look like it has run out
        this.amounts.defaultReturnValue(Integer.MAX_VALUE);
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
        return this.amounts.get(itemID);
    }

    void add(int itemID, int amount) {
        if (this.amounts.containsKey(itemID)) {
            this.amounts.put(itemID, this.amounts.get(itemID) + amount);
        }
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
        Int2IntOpenHashMap stored = new Int2IntOpenHashMap();
        Int2IntOpenHashMap planned = new Int2IntOpenHashMap();
        for (SettlementInventory storage : data.storageManager.getStorage()) {
            // The planned contents include what settlers are carrying here, but the game only updates them every 10
            // seconds and hasn't any before its first settlement job tick. Trust whichever is larger
            this.countItems(storage, false, stored);
            this.countItems(storage, true, planned);
            if (!stored.isEmpty()) {
                for (Int2IntMap.Entry entry : stored.int2IntEntrySet()) {
                    int itemID = entry.getIntKey();
                    this.add(itemID, Math.max(entry.getIntValue(), planned.remove(itemID)));
                }
                stored.clear();
            }
            if (!planned.isEmpty()) {
                for (Int2IntMap.Entry entry : planned.int2IntEntrySet()) {
                    this.add(entry.getIntKey(), entry.getIntValue());
                }
                planned.clear();
            }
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

    private void countItems(SettlementInventory storage, boolean planned, Int2IntOpenHashMap found) {
        // The planned contents are only reachable through this filter; matching nothing makes it visit every item
        storage.getItemCount(item -> {
            int itemID = item.item.getID();
            if (this.amounts.containsKey(itemID)) {
                found.addTo(itemID, item.getAmount());
            }
            return false;
        }, Integer.MAX_VALUE, planned);
    }
}
