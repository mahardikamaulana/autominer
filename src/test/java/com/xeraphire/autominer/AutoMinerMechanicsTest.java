package com.xeraphire.autominer;

import com.xeraphire.autominer.settings.AutoMinerConfig;
import com.xeraphire.autominer.settings.CustomSettingsLibBridge;
import necesse.engine.network.Packet;
import necesse.engine.network.PacketReader;
import necesse.engine.network.PacketWriter;
import necesse.engine.save.SaveData;
import necesse.inventory.Inventory;
import necesse.inventory.InventoryItem;
import necesse.inventory.item.Item;
import necesse.inventory.recipe.Tech;
import necesse.level.maps.levelData.settlementData.SettlementWorkstation;
import necesse.level.maps.levelData.settlementData.SettlementWorkstationRecipe;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AutoMinerMechanicsTest {

    private static final Unsafe UNSAFE;

    static {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            UNSAFE = (Unsafe) f.get(null);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @BeforeEach
    void setUp() {
        CustomSettingsLibBridge.resetCache();
        AutoMinerConfig.setRequireFuel(true);
        AutoMinerConfig.setMiningSpeed(1);
        AutoMinerConfig.setFuelDuration(1);
    }

    @AfterEach
    void tearDown() {
        AutoMinerConfig.setRequireFuel(true);
        AutoMinerConfig.setMiningSpeed(1);
        AutoMinerConfig.setFuelDuration(1);
    }

    private AutoMinerObjectEntity allocateEntity(AutoMinerDefinition def) throws Exception {
        AutoMinerObjectEntity entity = (AutoMinerObjectEntity) UNSAFE.allocateInstance(AutoMinerObjectEntity.class);
        Field defField = AutoMinerObjectEntity.class.getDeclaredField("definition");
        defField.setAccessible(true);
        defField.set(entity, def);
        return entity;
    }

    private static Field findField(Class<?> cls, String name) throws NoSuchFieldException {
        for (Class<?> curr = cls; curr != null; curr = curr.getSuperclass()) {
            try {
                return curr.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    private AutoMinerObject allocateObject(AutoMinerDefinition def, ProductionRecipe prodRecipe) throws Exception {
        AutoMinerObject obj = (AutoMinerObject) UNSAFE.allocateInstance(AutoMinerObject.class);
        Field defField = AutoMinerObject.class.getDeclaredField("definition");
        defField.setAccessible(true);
        defField.set(obj, def);
        obj.productionRecipe = prodRecipe;
        return obj;
    }

    @ParameterizedTest(name = "base={0}ms, speed={1}x -> expected={2}ms")
    @CsvSource({
            "4000, 1, 4000",
            "4000, 2, 2000",
            "4000, 10, 400",
            "8000, 1, 8000",
            "8000, 4, 2000",
            "8000, 10, 800",
            "12000, 3, 4000",
            "16000, 8, 2000",
            "24000, 6, 4000",
            "30000, 10, 3000",
            "100, 10, 50" // minimum floor of 50ms
    })
    @DisplayName("getProcessTime scales inversely with miningSpeed and respects 50ms minimum")
    void processTimeCalculation(int baseTimeMs, int speed, int expectedMs) throws Exception {
        AutoMinerDefinition def = new AutoMinerDefinition(
                "test", "objects/StoneAM", "TECH", "stone", 1, () -> null, "stone", 10, null, baseTimeMs
        );
        AutoMinerObjectEntity entity = allocateEntity(def);
        AutoMinerConfig.setMiningSpeed(speed);

        assertEquals(expectedMs, entity.getProcessTime( null));
    }

    @Test
    @DisplayName("getProcessTime falls back to defaultRecipeProcessTime (8000ms) when definition is null")
    void processTimeFallbackWhenDefinitionNull() throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(null);
        AutoMinerConfig.setMiningSpeed(2);
        assertEquals(4000, entity.getProcessTime(null));
    }

    private static AutoMinerDefinition findDefinition(String stringID) {
        for (AutoMinerDefinition def : AutoMinerDefinition.DEFINITIONS) {
            if (def.stringID.equals(stringID)) {
                return def;
            }
        }
        throw new IllegalArgumentException(stringID);
    }

    @ParameterizedTest(name = "speed={0}x, fuelDuration={1}x")
    @CsvSource({
            "1, 1", "10, 1", "1, 10", "10, 10", "3, 7", "7, 3"
    })
    @DisplayName("Wood miners yield exactly WOOD_LOG_RATIO logs per log burned regardless of settings")
    void woodMinerFuelRatioLocked(int speed, int duration) throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(findDefinition("automineroaklog"));
        AutoMinerConfig.setMiningSpeed(speed);
        AutoMinerConfig.setFuelDuration(duration);

        int logsPerLogBurned = entity.getFuelTime(null) / entity.getProcessTime(null);
        assertEquals(AutoMinerDefinition.WOOD_LOG_RATIO, logsPerLogBurned);
        assertEquals(0, entity.getFuelTime(null) % entity.getProcessTime(null));
    }

    @ParameterizedTest(name = "speed={0}x, fuelDuration={1}x")
    @CsvSource({
            "1, 1", "10, 1", "1, 10", "10, 10", "3, 7"
    })
    @DisplayName("Fuel skull miners yield 5 skulls per skull burned regardless of settings")
    void skullMinerFuelRatioLocked(int speed, int duration) throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(findDefinition("autominerfuelskull"));
        AutoMinerConfig.setMiningSpeed(speed);
        AutoMinerConfig.setFuelDuration(duration);

        assertEquals(5 * entity.getProcessTime(null), entity.getFuelTime(allocateInventoryItem("fuelskull")));
    }

    @ParameterizedTest(name = "speed={0}x -> {1}ms")
    @CsvSource({"1, 12000", "2, 6000", "10, 1200"})
    @DisplayName("Wood miners use the normal speed multiplier when fuel is not required")
    void woodMinerSpeedWhenFuelFree(int speed, int expectedMs) throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(findDefinition("automineroaklog"));
        AutoMinerConfig.setRequireFuel(false);
        AutoMinerConfig.setMiningSpeed(speed);
        AutoMinerConfig.setFuelDuration(10);

        assertEquals(expectedMs, entity.getProcessTime(null));
    }

    private InventoryItem allocateInventoryItem(String itemStringID) throws Exception {
        Item item = mock(Item.class);
        when(item.getStringID()).thenReturn(itemStringID);
        InventoryItem invItem = (InventoryItem) UNSAFE.allocateInstance(InventoryItem.class);
        Field itemField = InventoryItem.class.getDeclaredField("item");
        itemField.setAccessible(true);
        itemField.set(invItem, item);
        return invItem;
    }

    @ParameterizedTest(name = "durationMultiplier={0}x -> log={1}ms, fuelskull={2}ms")
    @CsvSource({
            "1, 60000, 120000",
            "2, 120000, 240000",
            "5, 300000, 600000",
            "10, 600000, 1200000"
    })
    @DisplayName("getFuelTime scales with fuelDuration and gives 2x burn time for fuelskull")
    void fuelTimeCalculation(int multiplier, int expectedLogTime, int expectedSkullTime) throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        AutoMinerConfig.setFuelDuration(multiplier);

        // Null item or regular log
        assertEquals(expectedLogTime, entity.getFuelTime(null));

        InventoryItem logInvItem = allocateInventoryItem("oaklog");
        assertEquals(expectedLogTime, entity.getFuelTime(logInvItem));

        // Fuel skull item (2x)
        InventoryItem skullInvItem = allocateInventoryItem("fuelskull");
        assertEquals(expectedSkullTime, entity.getFuelTime(skullInvItem));
        assertTrue(entity.isValidFuelItem(skullInvItem));
    }

    @Test
    @DisplayName("When requireFuel is false, getNextFuelBurnTime returns full fuel time without consuming")
    void freeFuelWhenRequireFuelFalse() throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        AutoMinerConfig.setRequireFuel(false);
        AutoMinerConfig.setFuelDuration(2);

        assertEquals(120000, entity.getNextFuelBurnTime(false));
        assertEquals(120000, entity.getNextFuelBurnTime(true));
    }

    @Test
    @DisplayName("Early and endgame miners are equally available and active")
    void allTiersAvailable() throws Exception {
        // Tier 1 miner (stone, 4000ms) and Tier 4 miner (ascendedshard, 30000ms)
        AutoMinerDefinition tier1Def = AutoMinerDefinition.DEFINITIONS[0];
        AutoMinerDefinition tier4Def = AutoMinerDefinition.DEFINITIONS[AutoMinerDefinition.DEFINITIONS.length - 1];

        AutoMinerObjectEntity tier4Entity = allocateEntity(tier4Def);

        ProductionRecipe dummyRecipe = mock(ProductionRecipe.class);
        AutoMinerObject tier1Obj = allocateObject(tier1Def, dummyRecipe);
        AutoMinerObject tier4Obj = allocateObject(tier4Def, dummyRecipe);

        AutoMinerConfig.setRequireFuel(false);
        assertEquals(60000, tier4Entity.getNextFuelBurnTime(false));
        assertTrue(tier4Entity.canUseFuel());
        assertEquals(1, tier4Obj.streamSettlementRecipes(null, 0, 0).count());
        assertEquals(1, tier1Obj.streamSettlementRecipes(null, 0, 0).count());
    }

    @Test
    @DisplayName("Toggling requireFuel from false to true takes away the free fuel that is left")
    void freeFuelCutoffWhenRequireFuelReEnabled() throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);

        AutoMinerConfig.setRequireFuel(false);
        assertTrue(entity.canUseFuel());
        assertEquals(60000, entity.getNextFuelBurnTime(true));
        assertTrue(entity.isBurningFreeFuel());
        setInt(entity, "remainingFuelTime", 40000);
        setInt(entity, "usedFuelTime", 20000);

        entity.applyRequireFuelSetting();
        assertEquals(40000, getInt(entity, "remainingFuelTime"));

        AutoMinerConfig.setRequireFuel(true);
        entity.applyRequireFuelSetting();
        assertEquals(0, getInt(entity, "remainingFuelTime"));
        assertEquals(0, getInt(entity, "usedFuelTime"));
        assertFalse(entity.isFuelRunning());
    }

    @Test
    @DisplayName("Fuel paid for with logs is kept when requireFuel is toggled")
    void paidFuelSurvivesRequireFuelToggle() throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        setInt(entity, "remainingFuelTime", 40000);

        AutoMinerConfig.setRequireFuel(false);
        entity.applyRequireFuelSetting();
        AutoMinerConfig.setRequireFuel(true);
        entity.applyRequireFuelSetting();
        assertEquals(40000, getInt(entity, "remainingFuelTime"));
    }

    private static void setInt(Object target, String field, int value) throws Exception {
        Field f = findField(target.getClass(), field);
        f.setAccessible(true);
        f.setInt(target, value);
    }

    private static int getInt(Object target, String field) throws Exception {
        Field f = findField(target.getClass(), field);
        f.setAccessible(true);
        return f.getInt(target);
    }

    @Test
    @DisplayName("The free-fuel flag and postponed catch-up survive a save/load round trip; the old keep-fuel toggle doesn't")
    void stateSurvivesSaveAndLoad() throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        AutoMinerConfig.setRequireFuel(false);
        entity.getNextFuelBurnTime(true);
        assertTrue(entity.isBurningFreeFuel());
        setInt(entity, "remainingFuelTime", 40000);
        // Saved by a version that still offered the toggle
        entity.setKeepFuelRunning(true);
        Field catchUpField = findField(AutoMinerObjectEntity.class, "catchUpTime");
        catchUpField.setAccessible(true);
        catchUpField.setLong(entity, 86_400_000L);

        // The base class saves its inventory, which the bare test entity lacks
        Field inventoryField = findField(AutoMinerObjectEntity.class, "inventory");
        UNSAFE.putObject(entity, UNSAFE.objectFieldOffset(inventoryField), new Inventory(6));

        SaveData save = new SaveData("OE");
        entity.addSaveData(save);
        AutoMinerObjectEntity restored = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        UNSAFE.putObject(restored, UNSAFE.objectFieldOffset(inventoryField), new Inventory(6));
        restored.applyLoadData(save.toLoadData());
        assertTrue(restored.isBurningFreeFuel());
        assertEquals(40000, getInt(restored, "remainingFuelTime"));
        assertFalse(restored.shouldKeepFuelRunning());
        assertEquals(86_400_000L, catchUpField.getLong(restored));

        // Reloaded with requireFuel enabled: the leftover free burn must not keep the miner running
        AutoMinerConfig.setRequireFuel(true);
        restored.applyRequireFuelSetting();
        assertEquals(0, getInt(restored, "remainingFuelTime"));
    }

    @Test
    @DisplayName("Clients follow the server's requireFuel from the progress packet, not their own config")
    void requireFuelSyncsToClients() throws Exception {
        AutoMinerObjectEntity server = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        AutoMinerConfig.setRequireFuel(false);

        Packet packet = new Packet();
        server.setupProgressPacket(new PacketWriter(packet));
        AutoMinerObjectEntity client = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        client.applyProgressPacket(new PacketReader(packet));

        AutoMinerConfig.setRequireFuel(true);
        assertTrue(client.canUseFuel());
        assertTrue(client.hasFuel());
    }

    @Test
    @DisplayName("getFuelRequestOptions respects requireFuel setting")
    void settlementFuelRequestOptions() throws Exception {
        AutoMinerObject obj = allocateObject(AutoMinerDefinition.DEFINITIONS[0], null);

        AutoMinerConfig.setRequireFuel(true);
        assertNotNull(obj.getFuelRequestOptions(null, 0, 0));

        AutoMinerConfig.setRequireFuel(false);
        assertNull(obj.getFuelRequestOptions(null, 0, 0));
    }

    private SettlementWorkstationRecipe allocateRecipeEntry(SettlementWorkstationRecipe.Mode mode, int modeCount) throws Exception {
        SettlementWorkstationRecipe recipe = (SettlementWorkstationRecipe) UNSAFE.allocateInstance(SettlementWorkstationRecipe.class);
        recipe.mode = mode;
        recipe.modeCount = modeCount;
        return recipe;
    }

    @ParameterizedTest(name = "{0} count={1} stored={2} -> {3}")
    @CsvSource({
            "DO_FOREVER, 0, 0, true",
            "DO_FOREVER, 5, 999, true",
            "DO_COUNT, 0, 0, false",
            "DO_COUNT, 1, 0, true",
            "DO_COUNT, 100, 999, true",
            "DO_UNTIL, 0, 0, false",
            "DO_UNTIL, 100, 0, true",
            "DO_UNTIL, 100, 99, true",
            "DO_UNTIL, 100, 100, false",
            "DO_UNTIL, 100, 150, false"
    })
    @DisplayName("Settlement recipe modes decide whether the miner should keep producing")
    void settlementDemandByMode(SettlementWorkstationRecipe.Mode mode, int modeCount, int stored, boolean expected) {
        assertEquals(expected, AutoMinerObjectEntity.hasDemand(mode, modeCount, () -> stored));
    }

    @ParameterizedTest(name = "{0} count={1} result={2} stored={3} -> {4} crafts")
    @CsvSource({
            "DO_FOREVER, 0, 2, 0, 2147483647",
            "DO_COUNT, 7, 2, 0, 7",
            "DO_COUNT, 0, 2, 0, 0",
            "DO_UNTIL, 1000, 2, 990, 5",
            "DO_UNTIL, 25, 2, 0, 13",
            "DO_UNTIL, 25, 2, 24, 1",
            "DO_UNTIL, 25, 2, 25, 0",
            "DO_UNTIL, 25, 1, 400, 0"
    })
    @DisplayName("Settlement recipe modes decide how many more crafts are wanted")
    void settlementDemandInCrafts(SettlementWorkstationRecipe.Mode mode, int modeCount, int resultAmount, int stored, int expected) {
        assertEquals(expected, AutoMinerObjectEntity.getDemandInCrafts(mode, modeCount, resultAmount, () -> stored));
    }

    @Test
    @DisplayName("Stored items are only counted for 'do until' recipes")
    void settlementDemandCountsStorageOnlyForDoUntil() {
        AutoMinerObjectEntity.hasDemand(SettlementWorkstationRecipe.Mode.DO_COUNT, 5, () -> fail("counted storage"));
        AutoMinerObjectEntity.hasDemand(SettlementWorkstationRecipe.Mode.DO_FOREVER, 5, () -> fail("counted storage"));
    }

    @Test
    @DisplayName("The first recipe entry that still wants output is the one credited")
    void settlementDemandRecipeOrder() throws Exception {
        SettlementWorkstationRecipe done = allocateRecipeEntry(SettlementWorkstationRecipe.Mode.DO_COUNT, 0);
        SettlementWorkstationRecipe removed = allocateRecipeEntry(SettlementWorkstationRecipe.Mode.DO_FOREVER, 0);
        removed.removed = true;
        SettlementWorkstationRecipe wanted = allocateRecipeEntry(SettlementWorkstationRecipe.Mode.DO_COUNT, 3);
        SettlementWorkstationRecipe later = allocateRecipeEntry(SettlementWorkstationRecipe.Mode.DO_FOREVER, 0);

        assertSame(wanted, AutoMinerObjectEntity.findDemandRecipe(List.of(done, removed, wanted, later), r -> () -> 0));
        assertNull(AutoMinerObjectEntity.findDemandRecipe(List.of(done, removed), r -> () -> 0));
        // A registered workstation with no recipes stays idle, like vanilla workstations
        assertNull(AutoMinerObjectEntity.findDemandRecipe(List.of(), r -> () -> 0));
    }

    @Test
    @DisplayName("Miners outside a settlement always produce; settlement miners only while a recipe wants output")
    void canProduceFollowsSettlementDemand() throws Exception {
        AutoMinerObjectEntity entity = allocateEntity(AutoMinerDefinition.DEFINITIONS[0]);
        assertTrue(entity.canProduce());

        Field workstationField = AutoMinerObjectEntity.class.getDeclaredField("settlementWorkstation");
        workstationField.setAccessible(true);
        workstationField.set(entity, UNSAFE.allocateInstance(SettlementWorkstation.class));
        assertFalse(entity.canProduce());

        Field demandField = AutoMinerObjectEntity.class.getDeclaredField("demandRecipe");
        demandField.setAccessible(true);
        demandField.set(entity, allocateRecipeEntry(SettlementWorkstationRecipe.Mode.DO_FOREVER, 0));
        assertTrue(entity.canProduce());
    }

    @Test
    @DisplayName("Settlers never queue no-op craft jobs at a miner")
    void settlersDoNotCraftAtMiner() throws Exception {
        AutoMinerObject obj = allocateObject(AutoMinerDefinition.DEFINITIONS[0], mock(ProductionRecipe.class));
        assertFalse(obj.canCurrentlyCraft(null, 0, 0, obj.productionRecipe));
    }
}
