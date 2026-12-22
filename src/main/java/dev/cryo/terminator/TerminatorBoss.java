package dev.cryo.terminator;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.*;

public class TerminatorBoss {

    private static final double MAX_HP = 500.0;
    private static final double DASH_SPEED_PER_TICK = 2.8; // 56 blocks/sec (faster than firework elytra)
    private static final double LONG_RANGE_TP_DISTANCE = 100.0;

    private static final Set<Material> UNBREAKABLE = EnumSet.of(
            Material.BEDROCK, Material.BARRIER, Material.END_PORTAL_FRAME,
            Material.END_PORTAL, Material.NETHER_PORTAL, Material.COMMAND_BLOCK,
            Material.CHAIN_COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK,
            Material.STRUCTURE_BLOCK, Material.JIGSAW, Material.REINFORCED_DEEPSLATE
    );

    private final CryoTerminatorPlugin plugin;
    private final WitherSkeleton entity;
    private final BossBar bossBar;
    private final BukkitRunnable aiTask;
    private final Random random = new Random();

    // Tracks cumulative damage dealt by each player (UUID + last known name)
    private final Map<UUID, Double> damageByPlayer = new HashMap<>();
    private final Map<UUID, String> playerNames = new HashMap<>();

    private int ticksAlive = 0;
    private int attackCooldown = 30;
    private int maceSlamCooldown = 100; // 5s initial grace in Phase 3, then 10s
    private int timeWithoutHit = 0;
    private int phase = 1;
    private boolean spawning = true;
    private boolean executingMaceSlam = false;
    private boolean deathHandled = false;

    public TerminatorBoss(CryoTerminatorPlugin plugin, Location spawnLoc) {
        this.plugin = plugin;

        this.entity = spawnLoc.getWorld().spawn(spawnLoc, WitherSkeleton.class, mob -> {
            mob.customName(Component.text("❄ CRYO TERMINATOR ❄", NamedTextColor.AQUA, TextDecoration.BOLD));
            mob.setCustomNameVisible(true);
            mob.setRemoveWhenFarAway(false);
            mob.setPersistent(true);
            mob.setAI(false);

            var maxHealth = mob.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealth != null) maxHealth.setBaseValue(MAX_HP);
            mob.setHealth(MAX_HP);

            var speed = mob.getAttribute(Attribute.MOVEMENT_SPEED);
            if (speed != null) speed.setBaseValue(0.36);

            var knockback = mob.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (knockback != null) knockback.setBaseValue(0.85);

            equipIceGear(mob);
        });

        plugin.registerBossEntity(this.entity.getUniqueId(), this);

        this.bossBar = Bukkit.createBossBar("§b§l❄ CRYO TERMINATOR — PHASE 1 ❄", BarColor.BLUE, BarStyle.SEGMENTED_10);
        this.bossBar.setVisible(true);

        this.aiTask = new BukkitRunnable() {
            @Override
            public void run() {
                tick();
            }
        };
        this.aiTask.runTaskTimer(plugin, 0L, 1L);
    }

    public UUID getEntityId() {
        return entity.getUniqueId();
    }

    public void recordPlayerDamage(Player player, double amount) {
        if (amount <= 0) return;
        UUID id = player.getUniqueId();
        playerNames.put(id, player.getName());
        damageByPlayer.merge(id, amount, Double::sum);
    }

    public void handleDeath() {
        if (deathHandled) return;
        deathHandled = true;
        broadcastHighestDamager();
        destroy(false);
    }

    private void broadcastHighestDamager() {
        UUID topId = null;
        double topDamage = -1.0;

        for (Map.Entry<UUID, Double> entry : damageByPlayer.entrySet()) {
            if (entry.getValue() > topDamage) {
                topDamage = entry.getValue();
                topId = entry.getKey();
            }
        }

        if (topId != null) {
            String name = playerNames.getOrDefault(topId, "Unknown");
            Bukkit.broadcast(Component.text("The highest damager dealer was " + name, NamedTextColor.AQUA));
        }
    }

    private void equipIceGear(LivingEntity mob) {
        EntityEquipment eq = mob.getEquipment();
        if (eq == null) return;

        ItemStack helm = new ItemStack(Material.PACKED_ICE);
        ItemStack chest = dyedArmor(Material.LEATHER_CHESTPLATE, Color.fromRGB(130, 225, 255));
        ItemStack legs = dyedArmor(Material.LEATHER_LEGGINGS, Color.fromRGB(90, 190, 240));
        ItemStack boots = dyedArmor(Material.LEATHER_BOOTS, Color.fromRGB(200, 245, 255));
        ItemStack weapon = new ItemStack(Material.DIAMOND_SWORD);
        weapon.addUnsafeEnchantment(Enchantment.SHARPNESS, 4);

        eq.setHelmet(helm);
        eq.setChestplate(chest);
        eq.setLeggings(legs);
        eq.setBoots(boots);
        eq.setItemInMainHand(weapon);
        eq.setItemInOffHand(new ItemStack(Material.TRIDENT));

        eq.setHelmetDropChance(0f);
        eq.setChestplateDropChance(0f);
        eq.setLeggingsDropChance(0f);
        eq.setBootsDropChance(0f);
        eq.setItemInMainHandDropChance(0f);
        eq.setItemInOffHandDropChance(0f);
    }

    private ItemStack dyedArmor(Material material, Color color) {
        ItemStack item = new ItemStack(material);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(color);
            meta.addEnchant(Enchantment.PROTECTION, 3, true);
            item.setItemMeta(meta);
        }
        return item;
    }

    private void tick() {
        if (!entity.isValid() || entity.isDead()) {
            handleDeath();
            return;
        }

        ticksAlive++;
        updatePhase();
        updateBossBar();

        if (spawning) {
            playSpawnAnimation();
            return;
        }

        if (ticksAlive % 4 == 0) {
            Particle aura = phase == 3 ? Particle.SOUL_FIRE_FLAME : Particle.SNOWFLAKE;
            entity.getWorld().spawnParticle(aura, entity.getLocation().add(0, 1.2, 0), 5, 0.4, 0.6, 0.4, 0.02);
        }

        Player target = findNearestTarget();
        if (target == null) return;

        entity.setTarget(target);
        double distance = entity.getLocation().distance(target.getLocation());

        if (distance >= LONG_RANGE_TP_DISTANCE) {
            teleportNearPlayer(target, 20.0);
            return;
        }

        if (phase == 3 && maceSlamCooldown > 0) {
            maceSlamCooldown--;
        }

        if (phase == 3 && !executingMaceSlam && maceSlamCooldown <= 0 && distance <= 7.5) {
            iceMaceSlamAttack(target);
            return;
        }

        int dashTriggerSeconds = (phase == 3) ? 3 : 5;
        if (ticksAlive % 20 == 0) {
            if (distance > 6.5) {
                timeWithoutHit++;
            } else {
                timeWithoutHit = Math.max(0, timeWithoutHit - 1);
            }
        }

        if (timeWithoutHit >= dashTriggerSeconds) {
            glacialDash(target);
            if (distance < 3.5) {
                timeWithoutHit = 0;
            }
            return;
        }

        if (attackCooldown > 0) {
            attackCooldown--;
            return;
        }

        performRandomAttack(target, distance);
    }

    private void iceMaceSlamAttack(Player target) {
        executingMaceSlam = true;
        maceSlamCooldown = 200;
        attackCooldown = 60;
        entity.setAI(false);

        EntityEquipment eq = entity.getEquipment();
        ItemStack previousMainHand = eq != null ? eq.getItemInMainHand() : null;
        if (eq != null) {
            eq.setItemInMainHand(new ItemStack(Material.MACE));
        }

        Location grabLoc = target.getLocation().clone();
        target.getWorld().playSound(grabLoc, Sound.ENTITY_WITHER_SHOOT, 1.4f, 1.4f);
        target.getWorld().spawnParticle(Particle.SNOWFLAKE, grabLoc.add(0, 1, 0), 35, 0.5, 1.0, 0.5, 0.1);

        Vector launch = target.getVelocity().setX(0).setZ(0);
        launch.setY(1.98);
        target.setVelocity(launch);
        plugin.armLandingFreeze(target.getUniqueId());

        new BukkitRunnable() {
            @Override
            public void run() {
                if (!entity.isValid() || !target.isOnline()) {
                    finishSlam(eq, previousMainHand);
                    cancel();
                    return;
                }

                Location above = target.getLocation().clone().add(0, 5.0, 0);
                entity.teleport(above);

                World world = target.getWorld();
                Location hitLoc = target.getLocation().add(0, 1.0, 0);

                world.spawnParticle(Particle.SNOWFLAKE, hitLoc, 60, 1.4, 1.2, 1.4, 0.25);
                world.spawnParticle(Particle.ITEM_SNOWBALL, hitLoc, 35, 1.0, 1.0, 1.0, 0.2);
                world.spawnParticle(Particle.SWEEP_ATTACK, hitLoc, 4, 0.6, 0.4, 0.6, 0.05);
                world.playSound(hitLoc, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 2.0f, 1.0f);
                world.playSound(hitLoc, Sound.BLOCK_GLASS_BREAK, 1.6f, 0.75f);

                target.damage(10.0 * damageMultiplier(), entity);
                target.setFreezeTicks(140);
                timeWithoutHit = 0;

                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (target.isOnline() && !plugin.isFrozen(target.getUniqueId())) {
                        plugin.applyFrozenStun(target.getUniqueId(), 2000L);
                    }
                }, 60L);

                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (entity.isValid()) {
                        Location ground = target.getLocation().clone().add(1.5, 0, 0);
                        ground.setY(world.getHighestBlockYAt(ground.getBlockX(), ground.getBlockZ()) + 1);
                        entity.teleport(ground);
                    }
                    finishSlam(eq, previousMainHand);
                }, 12L);
            }
        }.runTaskLater(plugin, 15L);
    }

    private void finishSlam(EntityEquipment eq, ItemStack previousMainHand) {
        if (eq != null && previousMainHand != null) {
            eq.setItemInMainHand(previousMainHand);
        }
        if (entity.isValid()) {
            entity.setAI(true);
        }
        executingMaceSlam = false;
    }

    private void updatePhase() {
        double ratio = entity.getHealth() / MAX_HP;
        int newPhase = ratio <= 0.33 ? 3 : (ratio <= 0.66 ? 2 : 1);

        if (newPhase > phase) {
            phase = newPhase;
            Location loc = entity.getLocation();
            World world = loc.getWorld();

            var speedAttr = entity.getAttribute(Attribute.MOVEMENT_SPEED);
            if (phase == 2) {
                if (speedAttr != null) speedAttr.setBaseValue(0.42);
                bossBar.setColor(BarColor.PURPLE);
                bossBar.setTitle("§9§l❄ CRYO TERMINATOR — PHASE 2: BLIZZARD ❄");
                Bukkit.broadcast(Component.text("❄ CryoTerminator entered Phase 2: BLIZZARD OVERDRIVE!", NamedTextColor.LIGHT_PURPLE));
                world.playSound(loc, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1.5f, 1.2f);
                world.spawnParticle(Particle.SONIC_BOOM, loc.clone().add(0, 1, 0), 1);
            } else if (phase == 3) {
                if (speedAttr != null) speedAttr.setBaseValue(0.48);
                bossBar.setColor(BarColor.RED);
                bossBar.setTitle("§c§l❄ CRYO TERMINATOR — PHASE 3: ABSOLUTE ZERO ❄");
                Bukkit.broadcast(Component.text("❄ CryoTerminator entered Phase 3: ABSOLUTE ZERO!", NamedTextColor.RED, TextDecoration.BOLD));
                world.playSound(loc, Sound.ENTITY_WITHER_SPAWN, 1.8f, 0.8f);
                world.spawnParticle(Particle.EXPLOSION, loc.clone().add(0, 1, 0), 4, 1, 1, 1, 0);
            }
        }
    }

    private int scaleCooldown(int base) {
        return switch (phase) {
            case 2 -> (int) Math.round(base * 0.8);
            case 3 -> (int) Math.round(base * 0.65);
            default -> base;
        };
    }

    private double damageMultiplier() {
        return switch (phase) {
            case 2 -> 1.25;
            case 3 -> 1.5;
            default -> 1.0;
        };
    }

    private void playSpawnAnimation() {
        Location loc = entity.getLocation();
        World world = loc.getWorld();

        double angle = ticksAlive * 0.4;
        double radius = 2.0 - (ticksAlive / 60.0) * 1.5;
        Location pLoc = loc.clone().add(Math.cos(angle) * radius, ticksAlive * 0.05, Math.sin(angle) * radius);
        world.spawnParticle(Particle.SNOWFLAKE, pLoc, 6, 0.1, 0.1, 0.1, 0.05);
        world.spawnParticle(Particle.CLOUD, pLoc, 2, 0.1, 0.1, 0.1, 0.01);

        if (ticksAlive % 10 == 0) {
            world.playSound(loc, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.6f + (ticksAlive / 60.0f));
        }

        if (ticksAlive >= 60) {
            spawning = false;
            entity.setAI(true);
            world.spawnParticle(Particle.SONIC_BOOM, loc.clone().add(0, 1, 0), 1);
            world.spawnParticle(Particle.ITEM_SNOWBALL, loc, 40, 1.2, 1.0, 1.2, 0.2);
            world.playSound(loc, Sound.ENTITY_WITHER_SPAWN, 1.5f, 1.6f);
        }
    }

    private void performRandomAttack(Player target, double distance) {
        if (distance <= 5.5) {
            int choice = random.nextInt(5);
            switch (choice) {
                case 0 -> comboAttack(target);
                case 1 -> critAttack(target);
                case 2 -> frostCageTrap(target);
                case 3 -> deepFreezeStun(target);
                case 4 -> cryoNovaExplosion(target);
            }
        } else if (distance <= 24.0) {
            if (random.nextBoolean()) {
                icicleCrossbowBarrage(target);
            } else {
                iceTridentStrike(target);
            }
        }
    }

    private void comboAttack(Player target) {
        attackCooldown = scaleCooldown(35);
        new BukkitRunnable() {
            int hits = 0;

            @Override
            public void run() {
                if (!entity.isValid() || !target.isOnline() || hits >= 3) {
                    cancel();
                    return;
                }
                if (entity.getLocation().distance(target.getLocation()) <= 6.0) {
                    target.damage(3.5 * damageMultiplier(), entity);
                    target.setFreezeTicks(Math.min(140, target.getFreezeTicks() + 30));
                    target.getWorld().spawnParticle(Particle.SWEEP_ATTACK, target.getLocation().add(0, 1, 0), 1);
                    target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 1.4f);
                }
                hits++;
            }
        }.runTaskTimer(plugin, 0L, 6L);
    }

    private void critAttack(Player target) {
        attackCooldown = scaleCooldown(45);
        target.damage(7.0 * damageMultiplier(), entity);
        target.setFreezeTicks(100);
        target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 20, 0.4, 0.5, 0.4, 0.2);
        target.getWorld().spawnParticle(Particle.SNOWFLAKE, target.getLocation().add(0, 1, 0), 15, 0.4, 0.5, 0.4, 0.1);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.2f, 0.9f);
    }

    private void iceTridentStrike(Player target) {
        attackCooldown = scaleCooldown(50);
        Location start = entity.getEyeLocation();
        Vector dir = target.getEyeLocation().toVector().subtract(start.toVector()).normalize();
        Trident trident = entity.getWorld().spawn(start.add(dir), Trident.class, t -> {
            t.setShooter(entity);
            t.setVelocity(dir.multiply(2.2));
            t.setDamage(6.0 * damageMultiplier());
        });
        entity.getWorld().playSound(start, Sound.ITEM_TRIDENT_THROW, 1.3f, 1.3f);
        Bukkit.getScheduler().runTaskLater(plugin, trident::remove, 80L);
    }

    private void frostCageTrap(Player target) {
        attackCooldown = scaleCooldown(70);
        Location feet = target.getLocation().getBlock().getLocation();
        if (feet.getBlock().getType() == Material.AIR) {
            feet.getBlock().setType(Material.COBWEB);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (feet.getBlock().getType() == Material.COBWEB) {
                    feet.getBlock().setType(Material.AIR);
                }
            }, 80L);
        }
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 2));
        target.getWorld().spawnParticle(Particle.ITEM_SNOWBALL, target.getLocation().add(0, 0.5, 0), 25, 0.5, 0.5, 0.5, 0.1);
        target.getWorld().playSound(target.getLocation(), Sound.BLOCK_SNOW_PLACE, 1.5f, 0.8f);
    }

    private void deepFreezeStun(Player target) {
        attackCooldown = scaleCooldown(80);
        target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 5));
        target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 35, 0));
        target.setFreezeTicks(140);
        target.getWorld().spawnParticle(Particle.SNOWFLAKE, target.getLocation().add(0, 1, 0), 30, 0.5, 0.8, 0.5, 0.05);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_HURT_FREEZE, 1.5f, 0.7f);
    }

    private void cryoNovaExplosion(Player target) {
        attackCooldown = scaleCooldown(65);
        Location center = entity.getLocation().add(0, 1, 0);
        center.getWorld().spawnParticle(Particle.EXPLOSION, center, 3, 0.5, 0.5, 0.5, 0);
        center.getWorld().spawnParticle(Particle.SNOWFLAKE, center, 40, 2.0, 1.0, 2.0, 0.15);
        center.getWorld().playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 1.5f);

        for (Entity nearby : entity.getNearbyEntities(5.5, 3.5, 5.5)) {
            if (nearby instanceof Player p) {
                Vector push = p.getLocation().toVector().subtract(center.toVector()).normalize().multiply(1.8);
                push.setY(0.65);
                p.setVelocity(push);
                p.damage(4.5 * damageMultiplier(), entity);
            }
        }
    }

    private void icicleCrossbowBarrage(Player target) {
        attackCooldown = scaleCooldown(85);
        new BukkitRunnable() {
            int shots = 0;

            @Override
            public void run() {
                if (!entity.isValid() || !target.isOnline() || shots >= 4) {
                    cancel();
                    return;
                }
                Location start = entity.getEyeLocation();
                Vector dir = target.getEyeLocation().toVector().subtract(start.toVector()).normalize();
                entity.getWorld().playSound(start, Sound.ITEM_CROSSBOW_SHOOT, 1.2f, 1.6f);

                for (double d = 1.0; d <= 24.0; d += 0.8) {
                    Location point = start.clone().add(dir.clone().multiply(d));
                    entity.getWorld().spawnParticle(Particle.SNOWFLAKE, point, 2, 0.05, 0.05, 0.05, 0.01);

                    if (point.distance(target.getEyeLocation()) < 1.3 || !point.getBlock().isPassable()) {
                        entity.getWorld().spawnParticle(Particle.EXPLOSION, point, 1);
                        entity.getWorld().playSound(point, Sound.BLOCK_GLASS_BREAK, 1.2f, 1.2f);
                        if (point.distance(target.getEyeLocation()) < 2.2) {
                            target.damage(4.0 * damageMultiplier(), entity);
                            Vector kb = dir.clone().multiply(1.2);
                            kb.setY(0.35);
                            target.setVelocity(kb);
                        }
                        break;
                    }
                }
                shots++;
            }
        }.runTaskTimer(plugin, 0L, 6L);
    }

    private void glacialDash(Player target) {
        Location current = entity.getLocation();
        Vector dir = target.getLocation().toVector().subtract(current.toVector()).normalize();
        double dist = current.distance(target.getLocation());
        double step = Math.min(DASH_SPEED_PER_TICK, dist);

        for (double d = 0.0; d <= step; d += 1.0) {
            Location check = current.clone().add(dir.clone().multiply(d));
            breakBlocksAround(check);
        }

        Location next = current.clone().add(dir.clone().multiply(step));
        next.setDirection(dir);
        entity.teleport(next);

        if (ticksAlive % 3 == 0) {
            current.getWorld().spawnParticle(Particle.SONIC_BOOM, next.clone().add(0, 1, 0), 1);
            current.getWorld().spawnParticle(Particle.SNOWFLAKE, next.clone().add(0, 1, 0), 12, 0.5, 0.5, 0.5, 0.1);
            current.getWorld().playSound(next, Sound.ENTITY_BREEZE_SHOOT, 1.1f, 0.9f);
        }
    }

    private void breakBlocksAround(Location center) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = 0; dy <= 2; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Block block = center.getBlock().getRelative(dx, dy, dz);
                    Material type = block.getType();
                    if (!type.isAir() && !UNBREAKABLE.contains(type) && type.getHardness() >= 0) {
                        block.getWorld().spawnParticle(Particle.BLOCK, block.getLocation().add(0.5, 0.5, 0.5),
                                6, 0.3, 0.3, 0.3, block.getBlockData());
                        block.setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    private void teleportNearPlayer(Player target, double radius) {
        World world = target.getWorld();
        Location base = target.getLocation();
        Location safeLoc = null;

        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            int x = base.getBlockX() + (int) Math.round(Math.cos(angle) * radius);
            int z = base.getBlockZ() + (int) Math.round(Math.sin(angle) * radius);
            int y = world.getHighestBlockYAt(x, z) + 1;
            Location candidate = new Location(world, x + 0.5, y, z + 0.5);

            if (candidate.getBlock().isPassable() && candidate.clone().add(0, 1, 0).getBlock().isPassable()) {
                safeLoc = candidate;
                break;
            }
        }

        if (safeLoc == null) {
            safeLoc = base.clone().add(radius, 1, 0);
        }

        entity.teleport(safeLoc);
        timeWithoutHit = 0;
        world.spawnParticle(Particle.SONIC_BOOM, safeLoc.clone().add(0, 1, 0), 1);
        world.spawnParticle(Particle.SNOWFLAKE, safeLoc.clone().add(0, 1, 0), 40, 1.0, 1.0, 1.0, 0.15);
        world.playSound(safeLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.6f, 0.7f);
    }

    private Player findNearestTarget() {
        Set<UUID> filter = plugin.getTargetFilter();
        Player nearest = null;
        double minDist = Double.MAX_VALUE;

        for (Player p : entity.getWorld().getPlayers()) {
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (!filter.isEmpty() && !filter.contains(p.getUniqueId())) continue;

            double d = p.getLocation().distanceSquared(entity.getLocation());
            if (d < minDist) {
                minDist = d;
                nearest = p;
            }
        }
        return nearest;
    }

    private void updateBossBar() {
        bossBar.setProgress(Math.max(0.0, Math.min(1.0, entity.getHealth() / MAX_HP)));

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().equals(entity.getWorld()) && p.getLocation().distanceSquared(entity.getLocation()) <= 64 * 64) {
                bossBar.addPlayer(p);
            } else {
                bossBar.removePlayer(p);
            }
        }
    }

    public void destroy() {
        destroy(false);
    }

    public void destroy(boolean announceTopDamager) {
        if (announceTopDamager) {
            broadcastHighestDamager();
        }
        aiTask.cancel();
        bossBar.removeAll();
        if (entity.isValid()) entity.remove();
        plugin.removeBoss(this);
    }
}
