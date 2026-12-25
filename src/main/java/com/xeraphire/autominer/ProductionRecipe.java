package com.xeraphire.autominer;

import necesse.inventory.recipe.Ingredient;
import necesse.inventory.recipe.Recipe;
import necesse.inventory.recipe.Tech;

/** The ingredient-less recipe a miner runs. */
public class ProductionRecipe extends Recipe {
    public ProductionRecipe(String resultStringID, int resultAmount, Tech tech) {
        super(resultStringID, resultAmount, tech, new Ingredient[0]);
    }

    /** Whether something, such as another mod, expects an event for every single craft. */
    boolean hasCraftedListeners() {
        return !this.craftedListeners.isEmpty();
    }
}
