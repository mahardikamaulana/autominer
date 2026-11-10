package com.xeraphire.autominer;

import com.xeraphire.autominer.settings.AutoMinerConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import necesse.engine.network.PacketReader;
import necesse.engine.network.PacketWriter;
import necesse.engine.save.LoadData;
import necesse.engine.save.SaveData;
import necesse.engine.world.worldData.SettlementsWorldData;
import necesse.entity.objectEntity.AnyLogFueledProcessingTechInventoryObjectEntity;
import necesse.inventory.InventoryItem;
import necesse.inventory.recipe.Recipe;
import necesse.inventory.recipe.Tech;
import necesse.level.maps.Level;
import necesse.level.maps.levelData.settlementData.ServerSettlementData;
import necesse.level.maps.levelData.settlementData.SettlementInventory;
import necesse.level.maps.levelData.settlementData.SettlementWorkstation;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationLevelObject;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationRecipe;

public class AutoMinerObjectEntity extends AnyLogFueledProcessingTechInventoryObjectEntity {
    public static int logFuelTime = 60000;
    public static int fuelSkullMultiplier = 2;
    public static int defaultRecipeProcessTime = 8000;
    // How often an idle miner re-reads its settlement recipes to see if it should start (or stop) again
    public static int settlementDemandRefreshMs = 1000;
    public final AutoMinerDefinition definition;
    private boolean burningFreeFuel = false;
    // Server-only: the settlement workstation this miner is registered as, or null when it runs standalone
    private SettlementWorkstation settlementWorkstation;
    // Server-only: the recipe entry that still wants output; null while managed means the settlement wants no more
    private SettlementWorkstationRecipe demandRecipe;
    // Server-only: settlement stock of the item at the last scan, plus what this miner has made since
    private int demandStoredEstimate;
    private long nextSettlementDemandCheck;

    public AutoMinerObjectEntity(Level level, AutoMinerDefinition definition, int x, int y, Tech... techs) {
        super(level, definition != null ? definition.stringID : "autominer", x, y, 2, 2, false, false, true, techs);
        this.definition = definition;
    }

    public boolean isBurningFreeFuel() {
        return this.burningFreeFuel;
    }

    @Override
    public boolean isFuelRunning() {
        if (this.burningFreeFuel && AutoMinerConfig.isRequireFuel()) {
            return false;
        }
        return super.isFuelRunning();
    }

    @Override
    public boolean isValidFuelItem(InventoryItem item) {
        if (item != null && item.item != null && "fuelskull".equals(item.item.getStringID())) {
            return true;
        }
        return super.isValidFuelItem(item);
    }

    @Override
    public int getFuelTime(InventoryItem item) {
        int duration = AutoMinerConfig.getFuelDuration();
        int baseTime = (item != null && item.item != null && "fuelskull".equals(item.item.getStringID()))
                ? logFuelTime * fuelSkullMultiplier
                : logFuelTime;
        return baseTime * Math.max(1, duration);
    }

    @Override
    public int getProcessTime(Recipe recipe) {
        if (this.definition != null && this.definition.isFuelRatioLocked() && AutoMinerConfig.isRequireFuel()) {
            // Tie output to fuel burn so wood miners always yield exactly fuelLogRatio logs per log, whatever the settings
            int duration = Math.max(1, AutoMinerConfig.getFuelDuration());
            return Math.max(50, logFuelTime * duration / this.definition.fuelLogRatio);
        }
        int baseTime = this.definition != null ? this.definition.processTimeMs : defaultRecipeProcessTime;
        int speed = Math.max(1, AutoMinerConfig.getMiningSpeed());
        return Math.max(50, baseTime / speed);
    }

    @Override
    public boolean canUseFuel() {
        if (!AutoMinerConfig.isRequireFuel()) {
            return true;
        }
        return super.canUseFuel();
    }

    @Override
    public int getNextFuelBurnTime(boolean consume) {
        if (!AutoMinerConfig.isRequireFuel()) {
            if (consume) {
                this.setBurningFreeFuel(true);
            }
            return this.getFuelTime(null);
        }
        int burnTime = this.itemToBurnTime(consume, (item) -> {
            if (this.isValidFuelItem(item)) {
                return this.getFuelTime(item);
            }
            return 0;
        });
        if (consume && burnTime > 0) {
            this.setBurningFreeFuel(false);
        }
        return burnTime;
    }

    // The production recipe has no ingredients, so without this gate the miner would run on any fuel it holds,
    // ignoring the settlement's "do X times" / "do until" limits
    public boolean canProduce() {
        return this.settlementWorkstation == null || this.demandRecipe != null;
    }

    @Override
    public void serverTick() {
        this.refreshSettlementDemand(false);
        super.serverTick();
    }

    @Override
    public NextProcessTask getNextProcessTask() {
        // A craft already under way always finishes: slot updates (fuel delivered, output taken) also land here,
        // and dropping the craft would waste the fuel it already burned
        if (this.lastProcessingHash == 0) {
            // Before each new craft, re-scan only once the cached demand looks used up, so offline catch-up
            // doesn't scan settlement storage once per craft
            if (this.settlementWorkstation != null && !this.isCachedDemandValid()) {
                this.refreshSettlementDemand(true);
            }
            if (!this.canProduce()) {
                return null;
            }
        }
        return super.getNextProcessTask();
    }

    private boolean isCachedDemandValid() {
        SettlementWorkstationRecipe recipe = this.demandRecipe;
        return recipe != null && !recipe.removed && hasDemand(recipe.mode, recipe.modeCount, () -> this.demandStoredEstimate);
    }

    @Override
    public boolean processInput() {
        if (!super.processInput()) {
            return false;
        }
        SettlementWorkstationRecipe recipe = this.demandRecipe;
        if (this.settlementWorkstation != null && recipe != null) {
            if (recipe.mode == SettlementWorkstationRecipe.Mode.DO_COUNT && recipe.modeCount > 0) {
                // Count real output against "do X times"; settlers no longer run their own no-op craft jobs here
                recipe.onCrafted(this.settlementWorkstation, 1);
            } else if (recipe.mode == SettlementWorkstationRecipe.Mode.DO_UNTIL) {
                this.demandStoredEstimate += recipe.recipe.resultAmount;
            }
        }
        return true;
    }

    // What this miner holds for settlers to collect; it has no inputs, so nothing else is "expected"
    public ArrayList<InventoryItem> getOutputItems() {
        ArrayList<InventoryItem> out = new ArrayList<>();
        for (int i = this.fuelSlots + this.inputSlots; i < this.inventory.getSize(); ++i) {
            InventoryItem item = this.inventory.getItem(i);
            if (item != null) {
                item.copy().combineOrAddToList(this.getLevel(), null, out, "add");
            }
        }
        return out;
    }

    private void refreshSettlementDemand(boolean force) {
        Level level = this.getLevel();
        if (level == null || !this.isServer()) {
            return;
        }
        long now = this.getWorldEntity().getTime();
        if (!force && now < this.nextSettlementDemandCheck) {
            return;
        }
        this.nextSettlementDemandCheck = now + settlementDemandRefreshMs;
        boolean couldProduce = this.canProduce();

        ServerSettlementData data = SettlementsWorldData.getSettlementsData(level).getServerDataAtTile(level.getIdentifier(), this.tileX, this.tileY);
        this.settlementWorkstation = data != null ? data.storageManager.getWorkstation(this.tileX, this.tileY) : null;
        // findDemandRecipe returns right after counting a matching "do until" entry, so the estimate is that entry's
        this.demandRecipe = this.settlementWorkstation != null
                ? findDemandRecipe(this.settlementWorkstation.recipes, recipe -> () -> this.demandStoredEstimate = countSettlementItems(data, recipe))
                : null;

        if (!couldProduce && this.canProduce()) {
            // Wake an idle miner; stopping waits for the current craft to finish
            this.forceNextUpdate();
        }
    }

    // First recipe entry, in the workstation's list order, that still wants output; null when none does (or none exist)
    static SettlementWorkstationRecipe findDemandRecipe(List<SettlementWorkstationRecipe> recipes, Function<SettlementWorkstationRecipe, IntSupplier> storedCount) {
        for (SettlementWorkstationRecipe recipe : recipes) {
            if (!recipe.removed && hasDemand(recipe.mode, recipe.modeCount, storedCount.apply(recipe))) {
                return recipe;
            }
        }
        return null;
    }

    static boolean hasDemand(SettlementWorkstationRecipe.Mode mode, int modeCount, IntSupplier storedCount) {
        switch (mode) {
            case DO_FOREVER:
                return true;
            case DO_COUNT:
                return modeCount > 0;
            case DO_UNTIL:
                return modeCount > 0 && storedCount.getAsInt() < modeCount;
            default:
                return false;
        }
    }

    // Worker-free version of the count vanilla "do until" uses: settlement storage plus items waiting in workstations
    private int countSettlementItems(ServerSettlementData data, SettlementWorkstationRecipe recipe) {
        Level level = this.getLevel();
        InventoryItem result = recipe.recipe.resultItem;
        Predicate<InventoryItem> filter = item -> item.equals(level, result, true, true, "equals");
        int max = recipe.modeCount;
        int count = 0;
        for (SettlementInventory storage : data.storageManager.getStorage()) {
            count += storage.getItemCount(filter, max - count, true);
            if (count >= max) {
                return count;
            }
        }
        for (SettlementWorkstation workstation : data.storageManager.getWorkstations()) {
            SettlementWorkstationLevelObject workstationObject = workstation.getWorkstationObject();
            if (workstationObject == null) {
                continue;
            }
            for (InventoryItem item : workstationObject.getCurrentAndFutureProcessingOutputs()) {
                if (item != null && filter.test(item)) {
                    count += item.getAmount();
                    if (count >= max) {
                        return count;
                    }
                }
            }
        }
        return count;
    }

    private void setBurningFreeFuel(boolean burningFreeFuel) {
        if (this.burningFreeFuel != burningFreeFuel) {
            this.burningFreeFuel = burningFreeFuel;
            // The flag rides on the progress packet, so clients see free-fuel cutoffs too
            this.markProgressDirty();
        }
    }

    // Persist the free-fuel flag so a free burn in progress can't survive a reload with requireFuel enabled
    @Override
    public void addSaveData(SaveData save) {
        super.addSaveData(save);
        save.addBoolean("burningFreeFuel", this.burningFreeFuel);
    }

    @Override
    public void applyLoadData(LoadData save) {
        super.applyLoadData(save);
        this.burningFreeFuel = save.getBoolean("burningFreeFuel", false);
    }

    @Override
    public void setupContentPacket(PacketWriter writer) {
        super.setupContentPacket(writer);
        writer.putNextBoolean(this.burningFreeFuel);
    }

    @Override
    public void applyContentPacket(PacketReader reader) {
        super.applyContentPacket(reader);
        this.burningFreeFuel = reader.getNextBoolean();
    }

    @Override
    public void setupProgressPacket(PacketWriter writer) {
        super.setupProgressPacket(writer);
        writer.putNextBoolean(this.burningFreeFuel);
    }

    @Override
    public void applyProgressPacket(PacketReader reader) {
        super.applyProgressPacket(reader);
        this.burningFreeFuel = reader.getNextBoolean();
    }
}
