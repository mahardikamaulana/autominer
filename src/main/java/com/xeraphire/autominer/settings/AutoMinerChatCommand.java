package com.xeraphire.autominer.settings;

import necesse.engine.commands.AutoComplete;
import necesse.engine.commands.ChatCommand;
import necesse.engine.commands.CommandLog;
import necesse.engine.commands.PermissionLevel;
import necesse.engine.localization.Localization;
import necesse.engine.localization.message.GameMessage;
import necesse.engine.localization.message.GameMessageBuilder;
import necesse.engine.localization.message.LocalMessage;
import necesse.engine.localization.message.StaticMessage;
import necesse.engine.network.client.Client;
import necesse.engine.network.server.Server;
import necesse.engine.network.server.ServerClient;

import java.util.ArrayList;
import java.util.List;

public class AutoMinerChatCommand extends ChatCommand {

    public AutoMinerChatCommand() {
        super("autominer", PermissionLevel.USER);
    }

    @Override
    public String getUsage() {
        return "status | speed <1-10> | fueltime <1-10> | requirefuel <true/false>";
    }

    @Override
    public String getAction() {
        return Localization.translate("autominer", "commandhelp");
    }

    // Commands count as cheats by default, which turns off achievements for the world. These are ordinary settings that
    // can also be changed in the Mod Settings Lib menu, and run() only lets admins change them on servers
    @Override
    public boolean isCheat() {
        return false;
    }

    @Override
    public String getCurrentUsage(Client client, Server server, ServerClient serverClient, String[] args) {
        return getUsage();
    }

    @Override
    public List<AutoComplete> autocomplete(Client client, Server server, ServerClient serverClient, String[] args) {
        List<AutoComplete> list = new ArrayList<>();
        if (args.length <= 1) {
            String curr = args.length == 1 ? args[0].toLowerCase() : "";
            for (String sub : new String[]{"status", "speed", "fueltime", "fuelduration", "requirefuel", "fuel"}) {
                if (sub.startsWith(curr)) {
                    list.add(new AutoComplete(args.length, sub));
                }
            }
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase();
            String curr = args[1].toLowerCase();
            if (sub.equals("requirefuel") || sub.equals("fuel")) {
                // The first parameter is how many trailing arguments to replace: only the value being typed
                if ("true".startsWith(curr)) list.add(new AutoComplete(1, "true"));
                if ("false".startsWith(curr)) list.add(new AutoComplete(1, "false"));
            } else if (sub.equals("speed") || sub.equals("fueltime") || sub.equals("fuelduration")) {
                if ("1".startsWith(curr)) list.add(new AutoComplete(1, "1"));
                if ("2".startsWith(curr)) list.add(new AutoComplete(1, "2"));
                if ("3".startsWith(curr)) list.add(new AutoComplete(1, "3"));
                if ("5".startsWith(curr)) list.add(new AutoComplete(1, "5"));
                if ("10".startsWith(curr)) list.add(new AutoComplete(1, "10"));
            }
        }
        return list;
    }

    @Override
    public boolean run(Client client, Server server, ServerClient serverClient, ArrayList<String> args, CommandLog log) {
        if (args.isEmpty() || args.get(0).equalsIgnoreCase("status")) {
            log.add(new GameMessageBuilder().append("=== ").append(new LocalMessage("autominer", "commandsettings")).append(" ==="));
            log.add(statusLine("requireFuel", onOrOff(AutoMinerConfig.isRequireFuel())));
            log.add(statusLine("miningSpeed", multiplier(AutoMinerConfig.getMiningSpeed())));
            log.add(statusLine("fuelDuration", multiplier(AutoMinerConfig.getFuelDuration())));
            return true;
        }

        boolean isSingleplayer = server != null && server.isSingleplayer();
        boolean isAdmin = serverClient == null || serverClient.getPermissionLevel().getLevel() >= PermissionLevel.ADMIN.getLevel();
        if (!isSingleplayer && !isAdmin) {
            log.add(new LocalMessage("autominer", "commandnopermission"));
            return false;
        }

        String val = args.size() > 1 ? args.get(1) : null;
        switch (val != null ? args.get(0).toLowerCase() : "") {
            case "speed": {
                Integer speed = parseMultiplier(val);
                if (speed == null) {
                    log.add(invalid(val, "1-10"));
                    return false;
                }
                AutoMinerConfig.setMiningSpeed(speed);
                CustomSettingsLibBridge.broadcastServerSettings(server);
                log.add(changed("miningSpeed", multiplier(AutoMinerConfig.getMiningSpeed())));
                return true;
            }
            case "fueltime":
            case "fuelduration": {
                Integer duration = parseMultiplier(val);
                if (duration == null) {
                    log.add(invalid(val, "1-10"));
                    return false;
                }
                AutoMinerConfig.setFuelDuration(duration);
                CustomSettingsLibBridge.broadcastServerSettings(server);
                log.add(changed("fuelDuration", multiplier(AutoMinerConfig.getFuelDuration())));
                return true;
            }
            case "requirefuel":
            case "fuel": {
                Boolean req = parseStrictBoolean(val);
                if (req == null) {
                    log.add(invalid(val, "true, false"));
                    return false;
                }
                AutoMinerConfig.setRequireFuel(req);
                CustomSettingsLibBridge.broadcastServerSettings(server);
                log.add(changed("requireFuel", onOrOff(AutoMinerConfig.isRequireFuel())));
                return true;
            }
            default:
                log.add(new LocalMessage("autominer", "commandusage", "usage", "/autominer " + this.getUsage()));
                return false;
        }
    }

    // Replies are sent as keys, so each player reads them in their own language. Setting names come from the settings GUI
    private static GameMessage statusLine(String setting, GameMessage value) {
        return new GameMessageBuilder().append("• ").append(new LocalMessage("settingsui", setting)).append(": ").append(value);
    }

    private static GameMessage changed(String setting, GameMessage value) {
        return new LocalMessage("autominer", "commandchanged", "setting", new LocalMessage("settingsui", setting)).addReplacement("value", value);
    }

    private static GameMessage onOrOff(boolean value) {
        return new LocalMessage("autominer", value ? "commandon" : "commandoff");
    }

    private static GameMessage multiplier(int value) {
        return new StaticMessage(value + "x");
    }

    private static GameMessage invalid(String input, String options) {
        return new LocalMessage("autominer", "commandinvalid", "input", input).addReplacement("options", options);
    }

    private static Integer parseMultiplier(String val) {
        try {
            int multiplier = Integer.parseInt(val);
            return multiplier >= 1 && multiplier <= 10 ? multiplier : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Boolean parseStrictBoolean(String val) {
        if ("true".equalsIgnoreCase(val)) {
            return Boolean.TRUE;
        }
        if ("false".equalsIgnoreCase(val)) {
            return Boolean.FALSE;
        }
        return null;
    }
}
