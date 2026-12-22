package dev.cryo.terminator;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.persistence.PersistentDataType;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public class TerminatorListener implements Listener {

    private final CryoTerminatorPlugin plugin;

    public TerminatorListener(CryoTerminatorPlugin plugin) {
        this.plugin = plugin;
    }

    // =========================================================================
    // 1. DAMAGE ISOLATION & TRACKING
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBossDamaged(EntityDamageEvent event) {
        TerminatorBoss boss = plugin.getBoss(event.getEntity());
        if (boss == null) return;

        if (!(event instanceof EntityDamageByEntityEvent byEntity)) {
            event.setCancelled(true);
            return;
        }

        Player attacker = resolvePlayerAttacker(byEntity.getDamager());
        if (attacker == null) {
            event.setCancelled(true);
            return;
        }

        double actualDamage = Math.min(boss.getEntity().getHealth(), event.getFinalDamage());
        if (actualDamage > 0) {
            boss.recordDamage(attacker.getUniqueId(), actualDamage);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onBossDealsDamage(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        boolean fromBoss = plugin.isBoss(damager);

        if (!fromBoss && damager instanceof Projectile proj) {
            if (proj.getShooter() instanceof Entity shooter && plugin.isBoss(shooter)) {
                fromBoss = true;
            } else if (proj.getPersistentDataContainer().has(TerminatorBoss.PROJECTILE_KEY, PersistentDataType.BYTE)) {
                fromBoss = true;
            }
        }

        if (!fromBoss) return;

        if (!(event.getEntity() instanceof Player)) {
            event.setCancelled(true);
            return;
        }

        if (damager instanceof Projectile) {
            event.setDamage(6.0);
            Player victim = (Player) event.getEntity();
            victim.setFreezeTicks(Math.min(200, victim.getFreezeTicks() + 80));
        }
    }

    private Player resolvePlayerAttacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    // =========================================================================
    // 2. DEATH & TOP DAMAGER ANNOUNCEMENT
    // =========================================================================

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBossDeath(EntityDeathEvent event) {
        TerminatorBoss boss = plugin.getBoss(event.getEntity());
        if (boss == null) return;

        event.getDrops().clear();
        event.setDroppedExp(250);

        Map<UUID, Double> damageMap = boss.getDamageMap();
        Optional<Map.Entry<UUID, Double>> topEntry = damageMap.entrySet().stream()
                .max(Comparator.comparingDouble(Map.Entry::getValue));

        if (topEntry.isPresent()) {
            UUID topUuid = topEntry.get().getKey();
            double dmg = topEntry.get().getValue();
            String name = Optional.ofNullable(Bukkit.getOfflinePlayer(topUuid).getName()).orElse("Unknown");

            Bukkit.broadcast(Component.text()
                    .append(Component.text("❄ CryoTerminator defeated! ", NamedTextColor.AQUA, TextDecoration.BOLD))
                    .append(Component.text("Top Damage Dealer: ", NamedTextColor.WHITE))
                    .append(Component.text(name, NamedTextColor.GOLD, TextDecoration.BOLD))
                    .append(Component.text(String.format(" (%.1f HP)", dmg), NamedTextColor.GRAY))
                    .build());
        } else {
            Bukkit.broadcast(Component.text("❄ CryoTerminator defeated!", NamedTextColor.AQUA, TextDecoration.BOLD));
        }

        plugin.unregisterBoss(event.getEntity().getUniqueId());
    }

    // =========================================================================
    // 3. PENDING LANDING FREEZE & 2000ms STUN-LOCK RESTRICTIONS
    // =========================================================================

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        if (player.isOnGround() && plugin.consumeLandingFreeze(uuid)) {
            plugin.applyFreeze(uuid, 2000L);
            player.setFreezeTicks(140);
            player.getWorld().playSound(player.getLocation(), Sound.BLOCK_GLASS_PLACE, 1.2f, 0.6f);
            player.getWorld().spawnParticle(Particle.SNOWFLAKE, player.getLocation().add(0, 1, 0), 35, 0.4, 0.8, 0.4, 0.05);
            player.sendActionBar(Component.text("❄ FROZEN FOR 2 SECONDS!", NamedTextColor.AQUA, TextDecoration.BOLD));
        }

        if (plugin.isFrozen(uuid)) {
            Location from = event.getFrom();
            Location to = event.getTo();
            if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
                Location locked = from.clone();
                locked.setYaw(to.getYaw());
                locked.setPitch(to.getPitch());
                event.setTo(locked);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerSwapHands(PlayerSwapHandItemsEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerChat(AsyncChatEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (plugin.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityToggleGlide(EntityToggleGlideEvent event) {
        if (event.getEntity() instanceof Player player && plugin.isFrozen(player.getUniqueId())) {
            if (event.isGliding()) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player player && plugin.isFrozen(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenAttackNonPlayer(EntityDamageByEntityEvent event) {
        Player attacker = resolvePlayerAttacker(event.getDamager());
        if (attacker != null && plugin.isFrozen(attacker.getUniqueId())) {
            if (!(event.getEntity() instanceof Player)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        plugin.consumeLandingFreeze(event.getPlayer().getUniqueId());
    }
}
