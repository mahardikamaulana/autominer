package com.xeraphire.autominer;

import com.xeraphire.autominer.settings.AutoMinerConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntSupplier;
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
import necesse.level.maps.levelData.settlementData.SettlementWorkstation;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationRecipe;

public class AutoMinerObjectEntity extends AnyLogFueledProcessingTechInventoryObjectEntity {
    public static int logFuelTime = 60000;
    public static int fuelSkullMultiplier = 2;
    public static int defaultRecipeProcessTime = 8000;
    // How often an idle miner re-reads its settlement recipes to see if it should start (or stop) again
    public static int settlementDemandRefreshMs = 1000;
    // Time jumps longer than this, such as after loading a region, are caught up in batches of crafts. Has to stay well
    // above the second or so that passes per tick while players sleep: catching up sends clients a packet every time
    public static int catchUpThresholdMs = 5000;
    // Real time all miners together may spend on catching up per window of about one server tick; the rest waits for
    // the next. Sending clients the results comes on top
    public static long catchUpBudgetNanos = 7_000_000L;
    private static final long CATCH_UP_WINDOW_NANOS = 50_000_000L;
    private static long catchUpWindowStart = System.nanoTime();
    private static long catchUpNanosUsed;
    public final AutoMinerDefinition definition;
    private boolean burningFreeFuel = false;
    // Server-only: the requireFuel value clients were last told
    private boolean announcedRequireFuel = true;
    // Client-only: the server's requireFuel, which this client's own config may not match; null before the first packet
    private Boolean serverRequireFuel;
    // Server-only: the settlement workstation this miner is registered as, or null when it runs standalone
    private SettlementWorkstation settlementWorkstation;
    // Server-only: the recipe entry that still wants output; null while managed means the settlement wants no more
    private SettlementWorkstationRecipe demandRecipe;
    // Server-only: the settlement's shared stock count, or null while standalone
    private SettlementStock settlementStock;
    private long nextSettlementDemandCheck;
    // Time still to catch up on when the budget ran out first
    private long catchUpTime;
    // Crafts finished while catching up that still have to be put in the output slots
    private int unstoredCrafts;

    public AutoMinerObjectEntity(Level level, AutoMinerDefinition definition, int x, int y, Tech... techs) {
        super(level, definition != null ? definition.stringID : "autominer", x, y, 2, 2, false, false, true, techs);
        this.definition = definition;
    }

    public boolean isBurningFreeFuel() {
        return this.burningFreeFuel;
    }

    private boolean isFuelRequired() {
        return this.serverRequireFuel != null ? this.serverRequireFuel : AutoMinerConfig.isRequireFuel();
    }

    // The miner starts and stops on its own, so keeping the fuel lit would only waste logs while it's idle
    @Override
    public boolean shouldBeAbleToChangeKeepFuelRunning() {
        return false;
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
            // Scale with fuel burn time and ignore speed, so each log or skull burned always yields the same output
            return this.definition.processTimeMs * Math.max(1, AutoMinerConfig.getFuelDuration());
        }
        int baseTime = this.definition != null ? this.definition.processTimeMs : defaultRecipeProcessTime;
        int speed = Math.max(1, AutoMinerConfig.getMiningSpeed());
        return Math.max(50, baseTime / speed);
    }

    @Override
    public boolean canUseFuel() {
        if (!this.isFuelRequired()) {
            return true;
        }
        return super.canUseFuel();
    }

    @Override
    public int getNextFuelBurnTime(boolean consume) {
        if (!this.isFuelRequired()) {
            if (consume) {
                this.burningFreeFuel = true;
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
            this.burningFreeFuel = false;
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
        this.applyRequireFuelSetting();
        this.refreshSettlementDemand(false);
        long now = this.useWorldTime ? this.getWorldEntity().getWorldTime() : this.getWorldEntity().getTime();
        long elapsed = this.lastTickedTime == 0L ? 0L : Math.max(0L, now - this.lastTickedTime);
        boolean outputFull = this.isOutputFull();
        if (outputFull || this.isOutOfFuel()) {
            if (this.isStopFinal(outputFull)) {
                // Nothing can change, but the base tick would retry the craft, or send clients a packet, on every tick.
                // With no time passed it only syncs the inventory and real changes
                this.lastTickedTime = now;
            }
        } else if (this.catchUpTime > 0L || elapsed > catchUpThresholdMs) {
            this.catchUpTime += elapsed;
            this.catchUpWithinBudget();
            // The time is dealt with, so leave only the syncing to the base tick
            this.lastTickedTime = now;
            boolean forceUpdate = this.forceUpdate;
            this.forceUpdate = false;
            super.serverTick();
            this.forceUpdate |= forceUpdate;
            return;
        }
        super.serverTick();
    }

    private boolean isOutputFull() {
        return this.lastProcessingHash != 0 && this.remainingProcessingTime <= 0 && this.getOutputSpaceInCrafts(1) == 0;
    }

    private boolean isOutOfFuel() {
        return this.lastProcessingHash != 0
                && this.remainingFuelTime <= 0
                && this.usedProcessingTime == 0
                && this.processingPaused
                && !this.canUseFuel();
    }

    // Whether the base tick has already put a stopped miner in its final state. Slot changes set forceUpdate
    private boolean isStopFinal(boolean outputFull) {
        if (this.forceUpdate) {
            return false;
        }
        return outputFull ? this.fuelPaused && !this.processingPaused : !this.fuelPaused && this.usedFuelTime == 0;
    }

    void catchUpWithinBudget() {
        long start = System.nanoTime();
        if (start - catchUpWindowStart >= CATCH_UP_WINDOW_NANOS) {
            catchUpWindowStart = start;
            catchUpNanosUsed = 0L;
        }
        long nanosLeft = catchUpBudgetNanos - catchUpNanosUsed;
        if (nanosLeft > 0L) {
            this.markProgressDirty();
            this.catchUpTime = this.catchUp(this.catchUpTime, start, nanosLeft);
            this.storeCrafts();
            catchUpNanosUsed += System.nanoTime() - start;
        }
    }

    // Same outcome as the base tick over this much time, but whole runs of crafts are done in one step. Returns the
    // time left when the nanoseconds since start are used up. A miner that stops loses the rest, like in the base tick
    private long catchUp(long time, long start, long maxNanos) {
        ProductionRecipe recipe = this.definition.object.productionRecipe;
        boolean canBatch = !recipe.hasCraftedListeners();
        int space = canBatch ? this.getOutputSpaceInCrafts(Integer.MAX_VALUE / recipe.resultAmount) : 0;
        boolean started = false;
        while (time > 0L || this.forceUpdate) {
            // Always take one step, so even a very slow server gets there
            if (started && System.nanoTime() - start > maxNanos) {
                return time;
            }
            started = true;
            if (this.forceUpdate) {
                this.forceUpdate = false;
                NextProcessTask next = this.getNextProcessTask();
                int nextHash = next != null ? next.recipeHash : 0;
                if (this.lastProcessingHash != nextHash || next == null) {
                    this.lastProcessingHash = nextHash;
                    this.remainingProcessingTime = next != null ? next.processTime : 0;
                    this.usedProcessingTime = 0;
                }
            }
            if (this.lastProcessingHash == 0) {
                // The settlement wants no more
                if (this.remainingFuelTime <= 0) {
                    this.usedFuelTime = 0;
                }
                this.fuelPaused = true;
                this.processingPaused = true;
                return 0L;
            }
            if (this.remainingFuelTime <= 0 && !this.useFuel(true)) {
                this.remainingProcessingTime += this.usedProcessingTime;
                this.usedProcessingTime = 0;
                this.processingPaused = true;
                this.usedFuelTime = 0;
                this.fuelPaused = false;
                return 0L;
            }
            this.processingPaused = false;

            int crafts = canBatch ? Math.min(space, this.getBatchSize(time)) : 0;
            if (crafts > 0) {
                int batchTime = crafts * this.remainingProcessingTime;
                this.remainingFuelTime -= batchTime;
                this.usedFuelTime += batchTime;
                time -= batchTime;
                space -= crafts;
                this.finishUnstoredCrafts(crafts);
                continue;
            }

            int step = (int)Math.max(0L, Math.min(time, Math.min(this.remainingFuelTime, this.remainingProcessingTime)));
            this.remainingFuelTime -= step;
            this.usedFuelTime += step;
            this.remainingProcessingTime -= step;
            this.usedProcessingTime += step;
            time -= step;
            boolean outputFull = false;
            if (this.remainingProcessingTime > 0) {
                this.fuelPaused = false;
            } else if (canBatch && space > 0) {
                --space;
                this.finishUnstoredCrafts(1);
            } else if (!canBatch && this.processInput()) {
                this.finishCraft();
            } else {
                this.fuelPaused = true;
                outputFull = true;
            }
            if (this.remainingFuelTime <= 0) {
                this.usedFuelTime = 0;
                this.fuelPaused = false;
                this.forceNextUpdate();
            }
            if (outputFull) {
                return 0L;
            }
        }
        return time;
    }

    private void finishUnstoredCrafts(int crafts) {
        this.unstoredCrafts += crafts;
        this.creditCrafts(crafts);
        this.finishCraft();
    }

    private void storeCrafts() {
        if (this.unstoredCrafts > 0) {
            Recipe recipe = this.definition.object.productionRecipe;
            int amount = this.unstoredCrafts * recipe.resultAmount;
            this.unstoredCrafts = 0;
            // Filling the slots forces an update, but whether one is due was already decided craft by craft
            boolean forceUpdate = this.forceUpdate;
            this.addOutput(recipe.resultItem.copy(amount));
            this.forceUpdate = forceUpdate;
            this.announceCrafts();
        }
    }

    private void finishCraft() {
        this.lastProcessingHash = 0;
        this.remainingProcessingTime = 0;
        this.usedProcessingTime = 0;
        this.forceNextUpdate();
    }

    // How many identical crafts, starting with the one just begun, fit before anything else happens: time or fuel
    // ends, or the settlement's limit is reached
    private int getBatchSize(long time) {
        int processTime = this.remainingProcessingTime;
        if (this.usedProcessingTime != 0 || processTime <= 0 || processTime != this.getProcessTime(null)) {
            return 0;
        }
        int crafts = (int)((Math.min(time, this.remainingFuelTime) - 1L) / processTime);
        return Math.min(crafts, this.getDemandInCrafts());
    }

    private int getDemandInCrafts() {
        if (this.settlementWorkstation == null) {
            return Integer.MAX_VALUE;
        }
        SettlementWorkstationRecipe recipe = this.demandRecipe;
        if (recipe == null || recipe.removed) {
            return 0;
        }
        return getDemandInCrafts(recipe.mode, recipe.modeCount, recipe.recipe.resultAmount, this.storedCount(recipe));
    }

    static int getDemandInCrafts(SettlementWorkstationRecipe.Mode mode, int modeCount, int resultAmount, IntSupplier storedCount) {
        switch (mode) {
            case DO_FOREVER:
                return Integer.MAX_VALUE;
            case DO_COUNT:
                return Math.max(0, modeCount);
            case DO_UNTIL:
                return modeCount > 0 ? Math.max(0, modeCount - storedCount.getAsInt() + resultAmount - 1) / resultAmount : 0;
            default:
                return 0;
        }
    }

    private int getOutputSpaceInCrafts(int maxCrafts) {
        Recipe recipe = this.definition.object.productionRecipe;
        return this.getOutputSpace(recipe.resultItem.copy(maxCrafts * recipe.resultAmount)) / recipe.resultAmount;
    }

    private int getOutputSpace(InventoryItem item) {
        return this.inventory.canAddItem(this.getLevel(), null, item, this.fuelSlots + this.inputSlots, this.inventory.getSize() - 1, "add", true, false);
    }

    // The base version tries it out on a copy of the whole inventory
    @Override
    public boolean canAddOutput(InventoryItem... outputItems) {
        return outputItems.length == 1 ? this.getOutputSpace(outputItems[0]) >= outputItems[0].getAmount() : super.canAddOutput(outputItems);
    }

    // Reacts to requireFuel changes, including ones made while this miner was unloaded
    void applyRequireFuelSetting() {
        boolean requireFuel = AutoMinerConfig.isRequireFuel();
        if (requireFuel != this.announcedRequireFuel) {
            this.announcedRequireFuel = requireFuel;
            this.markProgressDirty();
        }
        if (requireFuel && this.burningFreeFuel) {
            // The base tick keeps producing for as long as fuel time is left, so free fuel has to be taken away
            this.burningFreeFuel = false;
            this.remainingFuelTime = 0;
            this.usedFuelTime = 0;
            this.markProgressDirty();
            this.forceNextUpdate();
        }
    }

    @Override
    public NextProcessTask getNextProcessTask() {
        // A craft already under way always finishes: slot updates (fuel delivered, output taken) also land here,
        // and dropping the craft would waste the fuel it already burned
        if (this.lastProcessingHash == 0) {
            // Before each new craft, look for another recipe entry only once the current one looks used up
            if (this.settlementWorkstation != null && !this.isCachedDemandValid()) {
                // This can recount the settlement's stock, which has to include everything made so far
                this.storeCrafts();
                this.refreshSettlementDemand(true);
            }
            if (!this.canProduce()) {
                return null;
            }
        }
        // Without ingredients there is always a craft to do, so the base version's recipe search isn't needed
        Recipe recipe = this.definition.object.productionRecipe;
        return new NextProcessTask(recipe.getRecipeHash(), this.getProcessTime(recipe));
    }

    private boolean isCachedDemandValid() {
        SettlementWorkstationRecipe recipe = this.demandRecipe;
        return recipe != null && !recipe.removed && hasDemand(recipe.mode, recipe.modeCount, this.storedCount(recipe));
    }

    @Override
    public boolean processInput() {
        if (!super.processInput()) {
            return false;
        }
        this.creditCrafts(1);
        this.announceCrafts();
        return true;
    }

    private void creditCrafts(int crafts) {
        if (this.settlementWorkstation == null) {
            return;
        }
        Recipe made = this.definition.object.productionRecipe;
        this.settlementStock.add(made.resultItem.item.getID(), crafts * made.resultAmount);
        SettlementWorkstationRecipe recipe = this.demandRecipe;
        if (recipe != null && recipe.mode == SettlementWorkstationRecipe.Mode.DO_COUNT) {
            // Count real output against "do X times"; settlers no longer run their own no-op craft jobs here
            recipe.modeCount = Math.max(0, recipe.modeCount - crafts);
        }
    }

    // Tells players who have the workstation's settings open about the new "do X times" count
    private void announceCrafts() {
        SettlementWorkstationRecipe recipe = this.demandRecipe;
        if (this.settlementWorkstation != null && recipe != null && recipe.mode == SettlementWorkstationRecipe.Mode.DO_COUNT) {
            recipe.onCrafted(this.settlementWorkstation, 0);
        }
    }

    private IntSupplier storedCount(SettlementWorkstationRecipe recipe) {
        return () -> this.settlementStock.getAmount(recipe.recipe.resultItem.item.getID());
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
        this.settlementStock = this.settlementWorkstation != null ? SettlementStock.of(data) : null;
        // Only "do until" entries read the stock, so settlements without one never count it
        this.demandRecipe = this.settlementWorkstation != null
                ? findDemandRecipe(this.settlementWorkstation.recipes, recipe -> () -> {
                    this.settlementStock.recountIfOld(data, now, recipe.recipe.resultItem.item.getID());
                    return this.storedCount(recipe).getAsInt();
                })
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
        return getDemandInCrafts(mode, modeCount, 1, storedCount) > 0;
    }

    // Persist the free-fuel flag so a free burn in progress can't survive a reload with requireFuel enabled
    @Override
    public void addSaveData(SaveData save) {
        super.addSaveData(save);
        save.addBoolean("burningFreeFuel", this.burningFreeFuel);
        save.addLong("catchUpTime", this.catchUpTime);
    }

    @Override
    public void applyLoadData(LoadData save) {
        super.applyLoadData(save);
        this.burningFreeFuel = save.getBoolean("burningFreeFuel", false);
        this.catchUpTime = save.getLong("catchUpTime", 0L, false);
        // Older versions offered the keep-fuel toggle; it can't be switched off any more, so don't load it as on
        this.keepFuelRunning = false;
    }

    @Override
    public void setupContentPacket(PacketWriter writer) {
        super.setupContentPacket(writer);
        writer.putNextBoolean(AutoMinerConfig.isRequireFuel());
    }

    @Override
    public void applyContentPacket(PacketReader reader) {
        super.applyContentPacket(reader);
        this.serverRequireFuel = reader.getNextBoolean();
    }

    @Override
    public void setupProgressPacket(PacketWriter writer) {
        super.setupProgressPacket(writer);
        writer.putNextBoolean(AutoMinerConfig.isRequireFuel());
    }

    @Override
    public void applyProgressPacket(PacketReader reader) {
        super.applyProgressPacket(reader);
        this.serverRequireFuel = reader.getNextBoolean();
    }
}
