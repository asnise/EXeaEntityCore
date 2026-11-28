package com.exea.entity.core.command;

import com.exea.entity.core.ost.OstManager;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** /ost [on|off]: a player turns boss music on or off for themselves (kept in their player data). */
public class OstCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        OstManager ost = OstManager.get();
        String a = args.length > 0 ? args[0].toLowerCase() : "toggle";
        boolean on = switch (a) {
            case "on" -> true;
            case "off" -> false;
            default -> !ost.isPlayerMusic(p);
        };
        ost.setPlayerMusic(p, on);
        p.sendMessage(on ? ChatColor.GREEN + "Boss music: on" : ChatColor.GRAY + "Boss music: off (/ost on to hear it again)");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) for (String s : List.of("on", "off")) if (s.startsWith(args[0].toLowerCase())) out.add(s);
        return out;
    }
}
