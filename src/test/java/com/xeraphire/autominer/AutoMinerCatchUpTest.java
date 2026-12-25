package com.xeraphire.autominer;

import com.xeraphire.autominer.settings.AutoMinerConfig;
import com.xeraphire.autominer.settings.CustomSettingsLibBridge;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import necesse.engine.registries.GNDRegistry;
import necesse.engine.registries.IDData;
import necesse.engine.world.WorldEntity;
import necesse.engine.world.worldData.SettlementsWorldData;
import necesse.inventory.Inventory;
import necesse.inventory.InventoryItem;
import necesse.inventory.item.Item;
import necesse.level.maps.Level;
import necesse.level.maps.levelData.settlementData.ServerSettlementData;
import necesse.level.maps.levelData.settlementData.SettlementInventory;
import necesse.level.maps.levelData.settlementData.SettlementStorageManager;
import necesse.level.maps.levelData.settlementData.SettlementWorkstation;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationLevelObject;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationRecipe;
import necesse.level.maps.light.LightManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Answers;
import sun.misc.Unsafe;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Runs the real catch-up and stock count on real inventories, without loading the game's registries. */
class AutoMinerCatchUpTest {
    private static final int STONE = 1;
    private static final int SKULL = 2;
    private static final int STACK = 100;
    private static final long HOUR = 3_600_000L;

    private static final Unsafe UNSAFE;

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            UNSAFE = (Unsafe) f.get(null);
            // Items carry a data map whose type has to be registered; nothing else of the game is loaded
            GNDRegistry.instance.registerCore();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private long defaultBudget;
    private Item stone;
    private Item skull;

    @BeforeEach
    void setUp() throws Exception {
        CustomSettingsLibBridge.resetCache();
        AutoMinerConfig.setRequireFuel(true);
        AutoMinerConfig.setMiningSpeed(1);
        AutoMinerConfig.setFuelDuration(1);
        this.defaultBudget = AutoMinerObjectEntity.catchUpBudgetNanos;
        AutoMinerObjectEntity.catchUpBudgetNanos = Long.MAX_VALUE;
        this.stone = item(STONE, "stone");
        // Fuel skulls are recognised by name, so they work as fuel without the game's log registry
        this.skull = item(SKULL, "fuelskull");
    }

    @AfterEach
    void tearDown() {
        AutoMinerConfig.setRequireFuel(true);
        AutoMinerObjectEntity.catchUpBudgetNanos = this.defaultBudget;
    }

    @Test
    @DisplayName("Catching up makes what the time and fuel allow: 2 stone every 4 s, 30 crafts per skull")
    void catchUpMakesWhatTimeAllows() throws Exception {
        AutoMinerObjectEntity miner = miner(2);
        assertEquals(0L, catchUp(miner, 100_000L));
        assertEquals(50, stoneIn(miner));
        assertEquals(1, miner.inventory.getAmount(0));
    }

    @Test
    @DisplayName("A miner that runs out of fuel loses the rest of the time, even if fuel comes later")
    void leftoverTimeIsDroppedWithoutFuel() throws Exception {
        AutoMinerObjectEntity miner = miner(1);
        assertEquals(0L, catchUp(miner, HOUR));
        assertEquals(60, stoneIn(miner));

        miner.inventory.setItem(0, new InventoryItem(this.skull, 50));
        // In the game, every slot change does this
        miner.forceNextUpdate();
        assertEquals(0L, catchUp(miner, 0L));
        assertEquals(60, stoneIn(miner));
    }

    @Test
    @DisplayName("A miner whose output fills up loses the rest of the time, even if it is emptied later")
    void leftoverTimeIsDroppedWhenFull() throws Exception {
        AutoMinerObjectEntity miner = miner(50);
        assertEquals(0L, catchUp(miner, HOUR));
        assertEquals(2 * STACK, stoneIn(miner));

        miner.inventory.setItem(4, null);
        miner.inventory.setItem(5, null);
        miner.forceNextUpdate();
        catchUp(miner, 0L);
        // Only the craft that was finished but had no room
        assertEquals(2, stoneIn(miner));
    }

    @Test
    @DisplayName("Running out of budget postpones the work without changing the result")
    void budgetPostponesWithoutLoss() throws Exception {
        AutoMinerObjectEntity whole = miner(3);
        catchUp(whole, 250_000L);

        AutoMinerObjectEntity pieces = miner(3);
        AutoMinerObjectEntity.catchUpBudgetNanos = 0L;
        assertEquals(250_000L, catchUp(pieces, 250_000L));
        assertEquals(0, stoneIn(pieces));

        AutoMinerObjectEntity.catchUpBudgetNanos = 1L;
        int turns = 0;
        while ((long) get(pieces, "catchUpTime") > 0L) {
            assertTrue(++turns < 1000, "catch-up stalled");
            set(null, "catchUpNanosUsed", 0L);
            pieces.catchUpWithinBudget();
        }
        assertTrue(turns > 1);
        assertEquals(stoneIn(whole), stoneIn(pieces));
        for (String field : List.of("remainingFuelTime", "usedFuelTime", "remainingProcessingTime", "usedProcessingTime")) {
            assertEquals(get(whole, field), get(pieces, field), field);
        }
    }

    @Test
    @DisplayName("Sleeping, about a second per tick, stays out of the catch-up path")
    void sleepingIsNotCatchingUp() {
        // 50 ms plus 20 times that while everyone sleeps
        assertTrue(AutoMinerObjectEntity.catchUpThresholdMs > 2 * 1050);
    }

    @ParameterizedTest(name = "{0} {1} with {2} stored -> {3} made")
    @CsvSource({
            "DO_COUNT, 7, 0, 14",
            "DO_UNTIL, 100, 90, 10",
            "DO_UNTIL, 100, 91, 10",
            "DO_UNTIL, 100, 100, 0",
            "DO_UNTIL, 0, 0, 0",
            "DO_FOREVER, 1, 0, 200"
    })
    @DisplayName("Catching up stops at the settlement's limit")
    void catchUpStopsAtSettlementLimit(SettlementWorkstationRecipe.Mode mode, int count, int stored, int expected) throws Exception {
        AutoMinerObjectEntity miner = miner(50);
        SettlementWorkstationRecipe order = order(mode, count);
        SettlementWorkstation station = workstation(order);
        ServerSettlementData data = settlement(List.of(chest(List.of(stack(this.stone, stored)), List.of())), List.of(station));
        when(data.storageManager.getWorkstation(miner.tileX, miner.tileY)).thenReturn(station);
        SettlementsWorldData settlements = mock(SettlementsWorldData.class);
        when(settlements.getServerDataAtTile(any(), anyInt(), anyInt())).thenReturn(data);
        WorldEntity world = mock(WorldEntity.class);
        when(world.getWorldData("settlements")).thenReturn(settlements);
        Level level = miner.getLevel();
        when(level.isServer()).thenReturn(true);
        when(level.getWorldEntity()).thenReturn(world);
        set(miner, "worldEntity", world);
        set(miner, "settlementWorkstation", station);
        set(miner, "settlementStock", SettlementStock.of(data));

        assertEquals(0L, catchUp(miner, HOUR));
        assertEquals(expected, stoneIn(miner));
        if (mode == SettlementWorkstationRecipe.Mode.DO_COUNT) {
            assertEquals(0, order.modeCount);
        }
    }

    @ParameterizedTest(name = "real {0}, planned {1} -> {2}")
    @CsvSource({"990, 0, 990", "500, 570, 570", "400, 500, 500", "0, 30, 30", "0, 0, 0"})
    @DisplayName("Each chest counts the larger of its real and planned contents")
    void stockTrustsLargerChestCount(int real, int planned, int expected) throws Exception {
        ServerSettlementData data = settlement(
                List.of(chest(List.of(stack(this.stone, real)), List.of(stack(this.stone, planned)))),
                List.of(workstation(order(SettlementWorkstationRecipe.Mode.DO_UNTIL, 1000)))
        );
        SettlementStock stock = SettlementStock.of(data);
        stock.recountIfOld(data, 0L, STONE);
        assertEquals(expected, stock.getAmount(STONE));
    }

    @Test
    @DisplayName("The count adds up chests and workstation outputs, and is shared by the settlement")
    void stockAddsUpSettlement() throws Exception {
        SettlementWorkstation station = workstation(order(SettlementWorkstationRecipe.Mode.DO_UNTIL, 1000));
        SettlementWorkstationLevelObject stationObject = mock(SettlementWorkstationLevelObject.class);
        when(stationObject.getCurrentAndFutureProcessingOutputs()).thenReturn(new ArrayList<>(List.of(stack(this.stone, 7), stack(this.skull, 9))));
        when(station.getWorkstationObject()).thenReturn(stationObject);
        // The larger number is picked per chest, not for the total
        ServerSettlementData data = settlement(List.of(
                chest(List.of(stack(this.stone, 100), stack(this.stone, 20)), List.of()),
                chest(List.of(stack(this.stone, 5)), List.of(stack(this.stone, 50)))
        ), List.of(station));

        SettlementStock stock = SettlementStock.of(data);
        stock.recountIfOld(data, 0L, STONE);
        assertEquals(177, stock.getAmount(STONE));
        assertSame(stock, SettlementStock.of(data));
        assertNotSame(stock, SettlementStock.of(settlement(List.of(), List.of())));
    }

    @Test
    @DisplayName("Miners add their output between counts, which are a second apart")
    void stockIsRecountedEverySecond() throws Exception {
        List<InventoryItem> contents = new ArrayList<>(List.of(stack(this.stone, 10)));
        ServerSettlementData data = settlement(List.of(chest(contents, List.of())), List.of(workstation(order(SettlementWorkstationRecipe.Mode.DO_UNTIL, 1000))));
        SettlementStock stock = SettlementStock.of(data);
        stock.recountIfOld(data, 5000L, STONE);
        stock.add(STONE, 4);
        contents.add(stack(this.stone, 100));

        stock.recountIfOld(data, 5000L + SettlementStock.recountMs - 1, STONE);
        assertEquals(14, stock.getAmount(STONE));
        stock.recountIfOld(data, 5000L + SettlementStock.recountMs, STONE);
        assertEquals(110, stock.getAmount(STONE));
    }

    @Test
    @DisplayName("An item that wasn't counted yet never looks like it has run out, and is counted on request")
    void uncountedItemsReadAsEnough() throws Exception {
        ServerSettlementData data = settlement(List.of(chest(List.of(stack(this.stone, 10), stack(this.skull, 3)), List.of())), List.of());
        SettlementStock stock = SettlementStock.of(data);
        assertEquals(Integer.MAX_VALUE, stock.getAmount(STONE));

        stock.recountIfOld(data, 0L, STONE);
        stock.add(SKULL, 5);
        assertEquals(10, stock.getAmount(STONE));
        assertEquals(Integer.MAX_VALUE, stock.getAmount(SKULL));
        assertFalse(AutoMinerObjectEntity.hasDemand(SettlementWorkstationRecipe.Mode.DO_UNTIL, 65535, () -> stock.getAmount(SKULL)));

        stock.recountIfOld(data, 1L, SKULL);
        assertEquals(3, stock.getAmount(SKULL));
    }

    // ---- fixtures ----

    private AutoMinerObjectEntity miner(int skulls) throws Exception {
        ProductionRecipe recipe = mock(ProductionRecipe.class);
        when(recipe.getRecipeHash()).thenReturn(42);
        set(recipe, "resultItem", new InventoryItem(this.stone));
        set(recipe, "resultAmount", 2);
        AutoMinerObject object = (AutoMinerObject) UNSAFE.allocateInstance(AutoMinerObject.class);
        object.productionRecipe = recipe;
        AutoMinerDefinition definition = new AutoMinerDefinition("testminer", "objects/StoneAM", "TESTTECH", "stone", 2, () -> null, "stone", 25, null, 4000);
        definition.object = object;

        AutoMinerObjectEntity miner = (AutoMinerObjectEntity) UNSAFE.allocateInstance(AutoMinerObjectEntity.class);
        set(miner, "definition", definition);
        set(miner, "inventory", new Inventory(6));
        set(miner, "fuelSlots", 2);
        set(miner, "inputSlots", 2);
        Level level = mock(Level.class);
        set(level, "lightManager", mock(LightManager.class));
        set(miner, "level", level);
        miner.inventory.setItem(0, new InventoryItem(this.skull, skulls));
        miner.forceNextUpdate();
        return miner;
    }

    private static long catchUp(AutoMinerObjectEntity miner, long time) throws Exception {
        set(miner, "catchUpTime", time);
        set(null, "catchUpNanosUsed", 0L);
        miner.catchUpWithinBudget();
        return (long) get(miner, "catchUpTime");
    }

    private static int stoneIn(AutoMinerObjectEntity miner) {
        return miner.inventory.getAmount(4) + miner.inventory.getAmount(5);
    }

    private static Item item(int id, String stringID) throws Exception {
        Item item = mock(Item.class, Answers.CALLS_REAL_METHODS);
        IDData data = new IDData();
        data.setData(id, stringID);
        set(item, "idData", data);
        set(item, "stackSize", STACK);
        return item;
    }

    private static InventoryItem stack(Item item, int amount) {
        return new InventoryItem(item, amount);
    }

    private SettlementWorkstationRecipe order(SettlementWorkstationRecipe.Mode mode, int count) throws Exception {
        ProductionRecipe recipe = mock(ProductionRecipe.class);
        set(recipe, "resultItem", new InventoryItem(this.stone));
        set(recipe, "resultAmount", 2);
        SettlementWorkstationRecipe order = mock(SettlementWorkstationRecipe.class);
        order.recipe = recipe;
        order.mode = mode;
        order.modeCount = count;
        return order;
    }

    private static SettlementWorkstation workstation(SettlementWorkstationRecipe... orders) {
        SettlementWorkstation workstation = mock(SettlementWorkstation.class);
        workstation.recipes = new ArrayList<>(List.of(orders));
        return workstation;
    }

    private static SettlementInventory chest(List<InventoryItem> real, List<InventoryItem> planned) {
        SettlementInventory chest = mock(SettlementInventory.class);
        when(chest.getItemCount(any(), anyInt(), anyBoolean())).thenAnswer(call -> {
            Predicate<InventoryItem> filter = call.getArgument(0);
            boolean isPlanned = call.getArgument(2);
            return (isPlanned ? planned : real).stream().filter(filter).mapToInt(InventoryItem::getAmount).sum();
        });
        return chest;
    }

    private static ServerSettlementData settlement(List<SettlementInventory> chests, List<SettlementWorkstation> workstations) throws Exception {
        SettlementStorageManager storage = mock(SettlementStorageManager.class);
        when(storage.getStorage()).thenReturn(chests);
        when(storage.getWorkstations()).thenReturn(workstations);
        ServerSettlementData data = (ServerSettlementData) UNSAFE.allocateInstance(ServerSettlementData.class);
        set(data, "storageManager", storage);
        return data;
    }

    private static Field field(Object target, String name) throws NoSuchFieldException {
        for (Class<?> cls = target != null ? target.getClass() : AutoMinerObjectEntity.class; cls != null; cls = cls.getSuperclass()) {
            try {
                Field field = cls.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    // Reflection can set final instance fields, which most of the game's are
    private static void set(Object target, String name, Object value) throws Exception {
        field(target, name).set(target, value);
    }

    private static Object get(Object target, String name) throws Exception {
        return field(target, name).get(target);
    }
}
