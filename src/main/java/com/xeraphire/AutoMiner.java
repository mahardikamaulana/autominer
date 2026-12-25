package com.xeraphire;

import com.xeraphire.autominer.AutoMinerDefinition;
import com.xeraphire.autominer.AutoMinerName;
import com.xeraphire.autominer.AutoMinerObject;
import com.xeraphire.autominer.ProductionRecipe;
import com.xeraphire.autominer.settings.AutoMinerChatCommand;
import com.xeraphire.autominer.settings.AutoMinerConfig;
import necesse.engine.commands.CommandsManager;
import necesse.engine.localization.message.GameMessage;
import necesse.engine.modLoader.ModSettings;
import necesse.engine.modLoader.annotations.ModEntry;
import necesse.engine.registries.ObjectRegistry;
import necesse.engine.registries.RecipeTechRegistry;
import necesse.inventory.recipe.Ingredient;
import necesse.inventory.recipe.Recipe;
import necesse.inventory.recipe.Recipes;
import necesse.inventory.recipe.Tech;

@ModEntry
public class AutoMiner {

    public ModSettings initSettings() {
        return AutoMinerConfig.initSettings();
    }

    public void init() {
        GameMessage.registerClass("autominername", AutoMinerName.class);
        for (AutoMinerDefinition def : AutoMinerDefinition.DEFINITIONS) {
            // The second ID is the item whose name the tech shows, as in "Made in Stone Auto Miner"
            Tech tech = RecipeTechRegistry.registerTech(def.techID, def.stringID);
            AutoMinerObject obj = new AutoMinerObject(def, tech);
            def.tech = tech;
            def.object = obj;
            // Negative broker value: the game derives it from the station recipe, so miners can't be sold at a profit
            ObjectRegistry.registerObject(def.stringID, obj, -1.0f, true);
        }

        CommandsManager.registerServerCommand(new AutoMinerChatCommand());
    }

    public void initResources() {
    }

    public void postInit() {
        for (AutoMinerDefinition def : AutoMinerDefinition.DEFINITIONS) {
            // Recipe to craft the Auto Miner station
            Recipe stationRecipe = new Recipe(
                    def.stringID,
                    1,
                    def.craftStation.get(),
                    new Ingredient[]{new Ingredient(def.ingredientItem, def.ingredientAmount)}
            );
            if (def.showAfter != null) {
                stationRecipe.showAfter(def.showAfter);
            }
            Recipes.registerModRecipe(stationRecipe);

            // Recipe for the Auto Miner station to produce the resource
            ProductionRecipe productionRecipe = new ProductionRecipe(def.craftedItem, def.craftedAmount, def.tech);
            Recipes.registerModRecipe(productionRecipe);
            if (def.object != null) {
                def.object.productionRecipe = productionRecipe;
            }
        }
    }
}
