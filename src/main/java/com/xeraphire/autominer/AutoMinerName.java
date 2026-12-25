package com.xeraphire.autominer;

import java.util.HashMap;
import necesse.engine.localization.Language;
import necesse.engine.localization.Localization;
import necesse.engine.localization.message.DuplicateRichPresenceKeyException;
import necesse.engine.localization.message.GameMessage;
import necesse.engine.localization.message.LocalMessage;
import necesse.engine.network.PacketReader;
import necesse.engine.network.PacketWriter;
import necesse.engine.registries.ItemRegistry;
import necesse.engine.save.LoadData;
import necesse.engine.save.SaveData;

/**
 * A miner's name: "object.autominername" with the game's own name of the mined item, so translators only write one line
 * for all miners. A language can still name a single miner itself with "object.[miner ID]".
 */
public class AutoMinerName extends GameMessage {
    private String itemID;
    private LocalMessage ownName;
    private LocalMessage builtName;

    // Used by the game to read names from packets and saves
    public AutoMinerName() {
        this("null", "null");
    }

    public AutoMinerName(String minerID, String itemID) {
        this.setIDs(minerID, itemID);
    }

    private void setIDs(String minerID, String itemID) {
        this.itemID = itemID;
        this.ownName = new LocalMessage("object", minerID);
        // Looked up on use: miners get their names before the game has named its items
        this.builtName = new LocalMessage("object", "autominername", "item", message -> ItemRegistry.getLocalization(itemID));
    }

    private LocalMessage in(Language language) {
        return language.translationExists("object", this.ownName.key) ? this.ownName : this.builtName;
    }

    private LocalMessage current() {
        return this.in(Localization.getCurrentLang());
    }

    @Override
    public boolean isEmpty() {
        return false;
    }

    @Override
    public boolean hasUpdated() {
        return this.current().hasUpdated();
    }

    @Override
    public String translate() {
        return this.current().translate();
    }

    @Override
    public String setSteamRichPresence(HashMap<String, String> map, String key) throws DuplicateRichPresenceKeyException {
        return this.current().setSteamRichPresence(map, key);
    }

    @Override
    public boolean isMissingKey(Language language) {
        return this.in(language).isMissingKey(language);
    }

    @Override
    public boolean isSameAsEnglish(Language language) {
        return this.in(language).isSameAsEnglish(language);
    }

    @Override
    public String translateDebug(Language language) {
        return this.in(language).translateDebug(language);
    }

    @Override
    public boolean isSame(GameMessage message) {
        return message instanceof AutoMinerName && ((AutoMinerName)message).ownName.key.equals(this.ownName.key);
    }

    @Override
    protected void addPacketContent(PacketWriter writer) {
        writer.putNextString(this.ownName.key);
        writer.putNextString(this.itemID);
    }

    @Override
    protected void applyPacketContent(PacketReader reader) {
        String minerID = reader.getNextString();
        this.setIDs(minerID, reader.getNextString());
    }

    @Override
    public void addSaveData(SaveData save) {
        save.addUnsafeString("minerID", this.ownName.key);
        save.addUnsafeString("itemID", this.itemID);
    }

    @Override
    public void applyLoadData(LoadData save) {
        this.setIDs(save.getUnsafeString("minerID"), save.getUnsafeString("itemID"));
    }
}
