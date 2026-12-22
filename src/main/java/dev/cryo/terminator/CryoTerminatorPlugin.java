package dev.cryo.terminator;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class CryoTerminatorPlugin extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private final List<TerminatorBoss> activeBosses = new ArrayList<>();
    private final Map<UUID, TerminatorBoss> bossByEntityId = new HashMap<>();
    private final Set<UUID> targetFilter = new HashSet<>();

    private final Map<UUID, Long> frozenPlayers = new HashMap<>();
    private final Set<UUID> pendingLandingFreeze = new HashSet<>();

    @Override
    public void onEnable() {
        var cmd = getCommand("terminator");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("CryoTerminator enabled!");
    }

    @Override
    public void onDisable() {
        clearAll(false);
        frozenPlayers.clear();
        pendingLandingFreeze.clear();
    }

    public Set<UUID> getTargetFilter() {
        return targetFilter;
    }

    public void registerBossEntity(UUID entityId, TerminatorBoss boss) {
        bossByEntityId.put(entityId, boss);
    }

    public void removeBoss(TerminatorBoss boss) {
        activeBosses.remove(boss);
        bossByEntityId.remove(boss.getEntityId());
    }

    public void armLandingFreeze(UUID playerId) {
        pendingLandingFreeze.add(playerId);
    }

    public void applyFrozenStun(UUID playerId, long durationMillis) {
        pendingLandingFreeze.remove(playerId);
        frozenPlayers.put(playerId, System.currentTimeMillis() + durationMillis);
    }

    public boolean isFrozen(UUID playerId) {
        Long expiry = frozenPlayers.get(playerId);
        if (expiry == null) return false;
        if (System.currentTimeMillis() >= expiry) {
            frozenPlayers.remove(playerId);
            return false;
        }
        return true;
    }

    private void clearAll(boolean announceTopDamager) {
        for (TerminatorBoss boss : new ArrayList<>(activeBosses)) {
            boss.destroy(announceTopDamager);
        }
        activeBosses.clear();
        bossByEntityId.clear();
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        TerminatorBoss boss = bossByEntityId.get(event.getEntity().getUniqueId());
        if (boss == null) return;

        if (!(event instanceof EntityDamageByEntityEvent byEntity)) {
            event.setCancelled(true);
            return;
        }

        Entity damager = byEntity.getDamager();
        Player attacker = null;
        if (damager instanceof Player p) {
            attacker = p;
        } else if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            attacker = p;
        }

        if (attacker == null) {
            event.setCancelled(true);
            return;
        }

        boss.recordPlayerDamage(attacker, event.getFinalDamage());
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBossDealDamage(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        boolean isBoss = bossByEntityId.containsKey(damager.getUniqueId());
        boolean isBossProjectile = damager instanceof Projectile proj
                && proj.getShooter() instanceof Entity shooter
                && bossByEntityId.containsKey(shooter.getUniqueId());

        if ((isBoss || isBossProjectile) && !(event.getEntity() instanceof Player)) {
            event.setCancelled(true);
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void onBossDeath(EntityDeathEvent event) {
        TerminatorBoss boss = bossByEntityId.get(event.getEntity().getUniqueId());
        if (boss == null) return;
        boss.handleDeath();
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();

        if (pendingLandingFreeze.remove(id)) {
            if (player.isOnGround()) {
                applyFrozenStun(id, 2000L);
            } else {
                pendingLandingFreeze.add(id);
            }
        }

        if (isFrozen(id)) {
            Location from = event.getFrom();
            Location to = event.getTo();
            if (to != null && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
                Location lock = from.clone();
                lock.setYaw(to.getYaw());
                lock.setPitch(to.getPitch());
                event.setTo(lock);
            }
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSwapHands(PlayerSwapHandItemsEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (isFrozen(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGlide(EntityToggleGlideEvent event) {
        if (event.getEntity() instanceof Player p && isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player p && isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenPlayerAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker)) return;
        if (!isFrozen(attacker.getUniqueId())) return;

        if (!(event.getEntity() instanceof Player)) {
            event.setCancelled(true);
        }
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Component.text("Usage: /terminator <spawn|target|untarget|kill|clear> [player]", NamedTextColor.AQUA));
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Only players can spawn the CryoTerminator.", NamedTextColor.RED));
                    return true;
                }
                TerminatorBoss boss = new TerminatorBoss(this, player.getLocation());
                activeBosses.add(boss);
                sender.sendMessage(Component.text("❄ CryoTerminator deployed! (500 HP | 3 Phases)", NamedTextColor.AQUA));
            }
            case "target" -> {
                if (args.length < 2) {
                    sender.sendMessage(Component.text("Specify a player: /terminator target <player>", NamedTextColor.RED));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(Component.text("Player not found.", NamedTextColor.RED));
                    return true;
                }
                targetFilter.add(target.getUniqueId());
                sender.sendMessage(Component.text("❄ Added " + target.getName() + " to target lock.", NamedTextColor.AQUA));
            }
            case "untarget" -> {
                if (args.length < 2) {
                    targetFilter.clear();
                    sender.sendMessage(Component.text("❄ Cleared target lock. Hunting all players.", NamedTextColor.AQUA));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target != null) {
                    targetFilter.remove(target.getUniqueId());
                    sender.sendMessage(Component.text("❄ Removed " + target.getName() + " from target lock.", NamedTextColor.AQUA));
                }
            }
            case "kill", "clear" -> {
                clearAll(false);
                sender.sendMessage(Component.text("❄ All CryoTerminators terminated.", NamedTextColor.AQUA));
            }
            default -> sender.sendMessage(Component.text("Unknown subcommand.", NamedTextColor.RED));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return List.of("spawn", "target", "untarget", "kill", "clear");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("target") || args[0].equalsIgnoreCase("untarget"))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
