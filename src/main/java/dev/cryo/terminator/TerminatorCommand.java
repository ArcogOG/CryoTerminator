package dev.cryo.terminator;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class TerminatorCommand implements CommandExecutor, TabCompleter {

    private final CryoTerminatorPlugin plugin;

    public TerminatorCommand(CryoTerminatorPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("cryoterminator.admin")) {
            sender.sendMessage(Component.text("You do not have permission to use this command.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(Component.text("Usage: /terminator <spawn|target|untarget|kill|clear>", NamedTextColor.AQUA));
            return true;
        }

        String sub = args[0].toLowerCase();

        switch (sub) {
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Only players can run /terminator spawn.", NamedTextColor.RED));
                    return true;
                }
                plugin.spawnBoss(player.getLocation());
                player.sendMessage(Component.text("❄ CryoTerminator deployed! (500 HP | 3 Phases)", NamedTextColor.AQUA));
            }
            case "target" -> {
                if (2 > args.length) {
                    sender.sendMessage(Component.text("Usage: /terminator target <player>", NamedTextColor.RED));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(Component.text("Player not found: " + args[1], NamedTextColor.RED));
                    return true;
                }
                plugin.getTargetLockList().add(target.getUniqueId());
                sender.sendMessage(Component.text("❄ Target locked onto " + target.getName() + ".", NamedTextColor.AQUA));
            }
            case "untarget" -> {
                if (2 > args.length) {
                    plugin.getTargetLockList().clear();
                    sender.sendMessage(Component.text("❄ Target lock cleared. Hunting all players.", NamedTextColor.AQUA));
                } else {
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) {
                        sender.sendMessage(Component.text("Player not found: " + args[1], NamedTextColor.RED));
                        return true;
                    }
                    plugin.getTargetLockList().remove(target.getUniqueId());
                    sender.sendMessage(Component.text("❄ Removed " + target.getName() + " from target lock.", NamedTextColor.AQUA));
                }
            }
            case "kill", "clear" -> {
                plugin.clearAllBosses();
                sender.sendMessage(Component.text("❄ All CryoTerminators terminated.", NamedTextColor.AQUA));
            }
            default -> sender.sendMessage(Component.text("Unknown subcommand. Use: spawn, target, untarget, kill, clear", NamedTextColor.RED));
        }

        return true;
    }

    @Override
    public @Nullable List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        if (!sender.hasPermission("cryoterminator.admin")) return List.of();

        if (args.length == 1) {
            return filterPrefix(List.of("spawn", "target", "untarget", "kill", "clear"), args[0]);
        }

        if (args.length == 2) {
            String sub = args[0].toLowerCase();
            if (sub.equals("target")) {
                List<String> names = new ArrayList<>();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    names.add(p.getName());
                }
                return filterPrefix(names, args[1]);
            } else if (sub.equals("untarget")) {
                List<String> lockedNames = new ArrayList<>();
                for (UUID id : plugin.getTargetLockList()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) lockedNames.add(p.getName());
                }
                return filterPrefix(lockedNames, args[1]);
            }
        }

        return List.of();
    }

    private List<String> filterPrefix(List<String> options, String prefix) {
        String lower = prefix.toLowerCase();
        List<String> matches = new ArrayList<>();
        for (String opt : options) {
            if (opt.toLowerCase().startsWith(lower)) {
                matches.add(opt);
            }
        }
        return matches;
    }
}
