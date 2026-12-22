package dev.cryo.terminator;

import com.destroystokyo.paper.entity.Pathfinder;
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
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class TerminatorBoss {

    public static final NamespacedKey PROJECTILE_KEY = new NamespacedKey("cryoterminator", "boss_projectile");
    public static final NamespacedKey WARDEN_KEY = new NamespacedKey("cryoterminator", "healing_warden");

    private static final Map<UUID, Long> lastBurstWindowStart = new ConcurrentHashMap<>();
    private static final Map<UUID, Double> windowDamageTaken = new ConcurrentHashMap<>();

    private final CryoTerminatorPlugin plugin;
    private final WitherSkeleton entity;
    private final BossBar bossBar;
    private final Map<UUID, Double> damageMap = new HashMap<>();
    private final List<Warden> healingWardens = new ArrayList<>();

    private int tickCounter = 0;
    private int spawnAnimTicks = 60; // 3-second (60-tick) cinematic spawn animation
    private int phase = 1;
    private boolean phase3Unlocked = false;
    private boolean wardenRitualTriggered = false;
    private boolean shieldedByWardens = false;

    private int outOfCombatTicks = 0;
    private boolean horizontalFlying = false;
    private int abilityCooldown = 45;
    private int ultimateCheckCooldown = 140;

    private boolean performingMaceSlam = false;
    private int slamAirTicks = 0;
    private UUID slamTargetId = null;

    private boolean chargingExtinction = false;
    private int extinctionTicks = 0;

    public TerminatorBoss(CryoTerminatorPlugin plugin, Location spawnLoc) {
        this.plugin = plugin;
        World world = Objects.requireNonNull(spawnLoc.getWorld());

        this.entity = world.spawn(spawnLoc, WitherSkeleton.class, skel -> {
            skel.setInvulnerable(false);
            skel.setNoDamageTicks(0);
            skel.setRemoveWhenFarAway(false);
            skel.setPersistent(true);
            skel.setCanPickupItems(false);
            skel.setAI(false);
            skel.setGravity(false);
            skel.customName(Component.text("❄ CryoTerminator", NamedTextColor.AQUA, TextDecoration.BOLD));
            skel.setCustomNameVisible(true);

            if (skel.getAttribute(Attribute.MAX_HEALTH) != null) {
                skel.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500.0);
            }
            skel.setHealth(500.0);

            if (skel.getAttribute(Attribute.MOVEMENT_SPEED) != null) {
                skel.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(0.32);
            }
            if (skel.getAttribute(Attribute.FOLLOW_RANGE) != null) {
                skel.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(2048.0);
            }
            if (skel.getAttribute(Attribute.KNOCKBACK_RESISTANCE) != null) {
                skel.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(0.75);
            }
            if (skel.getAttribute(Attribute.ATTACK_DAMAGE) != null) {
                skel.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(10.0);
            }

            equipIceGear(skel);
        });

        this.bossBar = Bukkit.createBossBar(
                "§b§l❄ CryoTerminator §7[Phase 1]",
                BarColor.BLUE,
                BarStyle.SEGMENTED_10
        );
        this.bossBar.setProgress(1.0);
        world.playSound(spawnLoc, Sound.BLOCK_BEACON_ACTIVATE, 1.5f, 0.7f);
    }

    private void equipIceGear(WitherSkeleton skel) {
        EntityEquipment eq = skel.getEquipment();
        if (eq == null) return;

        // Upgraded Blue Ice crown + Diamond/Frost-Trimmed Ice Armor
        ItemStack helm = new ItemStack(Material.BLUE_ICE);
        helm.addUnsafeEnchantment(Enchantment.PROTECTION, 4);

        ItemStack chest = createTrimmedIceArmor(Material.LEATHER_CHESTPLATE, Color.fromRGB(90, 220, 255));
        ItemStack legs = createTrimmedIceArmor(Material.LEATHER_LEGGINGS, Color.fromRGB(50, 185, 255));
        ItemStack boots = createTrimmedIceArmor(Material.LEATHER_BOOTS, Color.fromRGB(170, 245, 255));

        ItemStack weapon = new ItemStack(Material.DIAMOND_SWORD);
        weapon.addUnsafeEnchantment(Enchantment.SHARPNESS, 3);

        eq.setHelmet(helm);
        eq.setChestplate(chest);
        eq.setLeggings(legs);
        eq.setBoots(boots);
        eq.setItemInMainHand(weapon);

        eq.setHelmetDropChance(0f);
        eq.setChestplateDropChance(0f);
        eq.setLeggingsDropChance(0f);
        eq.setBootsDropChance(0f);
        eq.setItemInMainHandDropChance(0f);
    }

    private ItemStack createTrimmedIceArmor(Material material, Color color) {
        ItemStack item = new ItemStack(material);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(color);
            meta.setUnbreakable(true);
            if (meta instanceof ArmorMeta armorMeta) {
                armorMeta.setTrim(new ArmorTrim(TrimMaterial.DIAMOND, TrimPattern.SILENCE));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private void handleSpawnAnimation() {
        spawnAnimTicks--;
        Location loc = entity.getLocation();
        World world = entity.getWorld();

        // Rising cryo vortex & floating pose during 3-second intro
        entity.setVelocity(new Vector(0, 0.03, 0));
        double angle = (60 - spawnAnimTicks) * 0.35;
        for (int i = 0; 2 > i; i++) {
            double a = angle + (i * Math.PI);
            Location spiral = loc.clone().add(Math.cos(a) * 1.4, (60 - spawnAnimTicks) * 0.04, Math.sin(a) * 1.4);
            world.spawnParticle(Particle.SNOWFLAKE, spiral, 3, 0.05, 0.05, 0.05, 0.01);
            world.spawnParticle(Particle.END_ROD, spiral, 1, 0, 0, 0, 0.0);
        }

        if (spawnAnimTicks % 15 == 0) {
            world.playSound(loc, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.4f, 0.6f + ((60 - spawnAnimTicks) * 0.015f));
        }

        if (0 >= spawnAnimTicks) {
            entity.setAI(true);
            entity.setGravity(true);
            world.playSound(loc, Sound.ENTITY_WITHER_SPAWN, 1.3f, 1.3f);
            world.playSound(loc, Sound.BLOCK_GLASS_BREAK, 1.4f, 0.6f);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, loc.clone().add(0, 1, 0), 1);
            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 1, 0), 70, 2.0, 1.2, 2.0, 0.15);
        }
    }
    public void tick() {
        if (!isValid()) return;
        tickCounter++;

        updatePhaseAndBossBar();

        if (spawnAnimTicks > 0) {
            handleSpawnAnimation();
            return;
        }

        if (shieldedByWardens) {
            handleWardenHealingRitual();
            return;
        }

        if (chargingExtinction) {
            handleExtinctionCharge();
            return;
        }

        Player target = acquireTarget();
        Location loc = entity.getLocation();
        World world = entity.getWorld();

        // Upgraded visuals: rotating Cryo Crown Halo + frost trail
        if (tickCounter % 2 == 0) {
            double haloAngle = tickCounter * 0.25;
            Location haloPt = loc.clone().add(Math.cos(haloAngle) * 0.65, 2.55, Math.sin(haloAngle) * 0.65);
            world.spawnParticle(Particle.END_ROD, haloPt, 1, 0, 0, 0, 0.0);
            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 1.2, 0), phase == 1 ? 5 : 10, 0.45, 0.7, 0.45, 0.02);
            if (phase >= 2) {
                world.spawnParticle(Particle.DUST, loc.clone().add(0, 1.0, 0), 6, 0.45, 0.6, 0.45,
                        new Particle.DustOptions(Color.AQUA, 1.3f));
            }
        }

        if (target == null) {
            setHorizontalFlightPose(false);
            return;
        }

        entity.setTarget(target);

        if (performingMaceSlam) {
            handleMaceSlamSequence(target);
            return;
        }

        double distance = loc.distance(target.getLocation());

        // Catch-up teleport if target is 100+ blocks away
        if (distance >= 100.0) {
            Location tpLoc = findSafeTeleportNear(target.getLocation());
            world.playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.7f);
            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 1, 0), 30, 0.5, 1.0, 0.5, 0.1);
            entity.teleport(tpLoc);
            world.playSound(tpLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 1.2f);
            world.spawnParticle(Particle.SNOWFLAKE, tpLoc.clone().add(0, 1, 0), 30, 0.5, 1.0, 0.5, 0.1);
            return;
        }

        if (distance > 14.0) {
            outOfCombatTicks++;
        } else {
            outOfCombatTicks = Math.max(0, outOfCombatTicks - 2);
        }

        // Horizontal Sonic-Boom Flight when closing big gaps or pursuing runners
        if ((distance > 20.0 || outOfCombatTicks >= 100) && distance > 4.5) {
            performHorizontalFlight(target);
        } else {
            setHorizontalFlightPose(false);
        }

        // Smart block breaking: ONLY if no direct path exists or path is very long
        if (shouldBreakBlocksForPath(target, distance)) {
            tunnelThroughBlocks(target);
        }

        // Phase 3 Rare One-Shot Ultimate check (20% chance)
        if (phase == 3) {
            if (ultimateCheckCooldown > 0) {
                ultimateCheckCooldown--;
            } else {
                ultimateCheckCooldown = 220;
                if (0.20 > ThreadLocalRandom.current().nextDouble()) {
                    startExtinctionUltimate();
                    return;
                }
            }
        }

        if (abilityCooldown > 0) {
            abilityCooldown--;
        } else {
            // 15% chance to intentionally leap away to range and fire a long-range attack
            if (10.0 >= distance && 0.15 > ThreadLocalRandom.current().nextDouble()) {
                performTacticalRangedRetreat(target);
            } else {
                executePhaseAttack(target, distance);
            }
        }
    }

    private void performTacticalRangedRetreat(Player target) {
        setHorizontalFlightPose(false);
        Location loc = entity.getLocation();
        World world = entity.getWorld();

        Vector away = loc.toVector().subtract(target.getLocation().toVector()).setY(0);
        if (0.01 > away.lengthSquared()) {
            away = new Vector(1, 0, 0);
        }
        away.normalize().multiply(1.55).setY(0.55);
        entity.setVelocity(away);

        world.playSound(loc, Sound.ENTITY_BREEZE_JUMP, 1.2f, 1.3f);
        world.spawnParticle(Particle.CLOUD, loc.clone().add(0, 0.5, 0), 20, 0.5, 0.2, 0.5, 0.1);

        abilityCooldown = 48;

        // Follow up 0.5s later with a dedicated long-range attack
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!isValid() || !target.isOnline() || target.isDead()) return;
            int roll = ThreadLocalRandom.current().nextInt(3);
            if (roll == 0) {
                attackCryoRailgunBeam(target);
            } else if (roll == 1) {
                attackCryoShatterVolley(target);
            } else {
                attackTridentStrike(target);
            }
        }, 10L);
    }

    private void setHorizontalFlightPose(boolean flying) {
        if (horizontalFlying == flying) return;
        horizontalFlying = flying;
        entity.setSwimming(flying);
        entity.setGliding(flying);
        entity.setGravity(!flying);
    }

    private void performHorizontalFlight(Player target) {
        setHorizontalFlightPose(true);
        Location loc = entity.getLocation();
        World world = entity.getWorld();

        Vector dir = target.getEyeLocation().toVector().subtract(loc.toVector());
        if (0.01 > dir.lengthSquared()) return;
        dir.normalize();

        Location next = loc.clone().add(dir.clone().multiply(1.15));
        next.setDirection(dir);

        if (next.getBlock().getType().isAir() && next.clone().add(0, 1, 0).getBlock().getType().isAir()) {
            entity.teleport(next);
        } else {
            entity.setVelocity(dir.multiply(1.15));
        }

        if (tickCounter % 4 == 0) {
            world.spawnParticle(Particle.SONIC_BOOM, loc.clone().add(0, 0.8, 0), 1);
            world.playSound(loc, Sound.ENTITY_BREEZE_SLIDE, 0.8f, 1.5f);
        }
    }

    private boolean shouldBreakBlocksForPath(Player target, double straightDistance) {
        if (2.5 >= straightDistance) return false;
        Pathfinder.PathResult path = entity.getPathfinder().findPath(target);
        if (path == null || path.getFinalPoint() == null) {
            return true;
        }
        double endDistToTarget = path.getFinalPoint().distance(target.getLocation());
        if (endDistToTarget > 3.5) {
            return true;
        }
        int pathNodes = path.getPoints().size();
        return pathNodes > 28 || pathNodes > (straightDistance * 2.5);
    }
    private void updatePhaseAndBossBar() {
        double hp = Math.max(0.0, entity.getHealth());
        double maxHp = 500.0;
        bossBar.setProgress(Math.min(1.0, hp / maxHp));

        if (166.0 >= hp) {
            phase3Unlocked = true;
        }

        int newPhase;
        if (phase3Unlocked) {
            newPhase = 3;
        } else if (333.0 >= hp) {
            newPhase = 2;
        } else {
            newPhase = 1;
        }

        if (newPhase != phase) {
            phase = newPhase;
            World world = entity.getWorld();
            Location loc = entity.getLocation();
            world.playSound(loc, Sound.ENTITY_WITHER_SPAWN, 1.0f, 1.5f);
            world.spawnParticle(Particle.EXPLOSION, loc.clone().add(0, 1, 0), 3, 0.5, 0.5, 0.5, 0.0);

            if (phase == 2) {
                bossBar.setTitle("§3§l❄ CryoTerminator §b[Phase 2: Blizzard Overdrive]");
                bossBar.setColor(BarColor.WHITE);
                entity.customName(Component.text("❄ CryoTerminator [OVERDRIVE]", NamedTextColor.AQUA, TextDecoration.BOLD));
            } else if (phase == 3) {
                bossBar.setTitle("§f§l❄ CryoTerminator §d[Phase 3: Absolute Zero]");
                bossBar.setColor(BarColor.PURPLE);
                entity.customName(Component.text("❄ CryoTerminator [ABSOLUTE ZERO]", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
                EntityEquipment eq = entity.getEquipment();
                if (eq != null) {
                    ItemStack mace = new ItemStack(Material.MACE);
                    mace.addUnsafeEnchantment(Enchantment.DENSITY, 3);
                    eq.setItemInMainHand(mace);
                }
                if (!wardenRitualTriggered) {
                    startWardenHealingRitual();
                }
            }
        }

        Set<UUID> viewers = new HashSet<>();
        for (Player p : entity.getWorld().getPlayers()) {
            if (14400 >= p.getLocation().distanceSquared(entity.getLocation())) {
                bossBar.addPlayer(p);
                viewers.add(p.getUniqueId());
            }
        }
        for (Player p : new ArrayList<>(bossBar.getPlayers())) {
            if (!viewers.contains(p.getUniqueId())) {
                bossBar.removePlayer(p);
            }
        }
    }

    private void startWardenHealingRitual() {
        wardenRitualTriggered = true;
        shieldedByWardens = true;
        setHorizontalFlightPose(false);

        World world = entity.getWorld();
        Location base = entity.getLocation();
        Location skyPos = base.clone().add(0, 20.0, 0);

        for (int y = 0; 2 >= y; y++) {
            Block b = skyPos.clone().add(0, y, 0).getBlock();
            if (isBreakableByBoss(b)) b.setType(Material.AIR, false);
        }

        entity.teleport(skyPos);
        entity.setGravity(false);
        entity.setVelocity(new Vector(0, 0, 0));

        for (int i = -1; 1 >= i; i += 2) {
            Location wLoc = base.clone().add(i * 4.0, 0.5, 0);
            int highestY = world.getHighestBlockYAt(wLoc);
            wLoc.setY(highestY + 1.0);

            Warden warden = world.spawn(wLoc, Warden.class, w -> {
                w.customName(Component.text("☣ Cryo Conduit Warden", NamedTextColor.GREEN, TextDecoration.BOLD));
                w.setCustomNameVisible(true);
                w.setRemoveWhenFarAway(false);
                w.getPersistentDataContainer().set(WARDEN_KEY, PersistentDataType.BYTE, (byte) 1);
            });
            healingWardens.add(warden);
        }

        Bukkit.broadcast(Component.text("❄ CryoTerminator ascended! Defeat both Cryo Conduit Wardens to break its shield!", NamedTextColor.GREEN, TextDecoration.BOLD));
        world.playSound(skyPos, Sound.ENTITY_WARDEN_ROAR, 1.5f, 0.8f);
    }

    private void handleWardenHealingRitual() {
        healingWardens.removeIf(w -> w == null || w.isDead() || !w.isValid());

        if (healingWardens.isEmpty()) {
            shieldedByWardens = false;
            entity.setGravity(true);
            entity.getWorld().playSound(entity.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.5f, 0.7f);
            Bukkit.broadcast(Component.text("❄ Shield shattered! CryoTerminator returns to battle!", NamedTextColor.AQUA, TextDecoration.BOLD));
            return;
        }

        entity.setVelocity(new Vector(0, 0, 0));
        Location bossCenter = entity.getLocation().add(0, 1.2, 0);
        World world = entity.getWorld();

        double healPerTick = (500.0 * 0.005) / 20.0;
        double totalHeal = healPerTick * healingWardens.size();
        entity.setHealth(Math.min(500.0, entity.getHealth() + totalHeal));

        Particle.DustOptions greenLaser = new Particle.DustOptions(Color.fromRGB(40, 255, 80), 1.4f);
        for (Warden warden : healingWardens) {
            Location start = warden.getEyeLocation();
            drawBeam(world, start, bossCenter, greenLaser, 0.45);
        }

        if (tickCounter % 10 == 0) {
            world.spawnParticle(Particle.HAPPY_VILLAGER, bossCenter, 10, 0.6, 0.8, 0.6, 0.05);
        }
    }

    private Player acquireTarget() {
        Set<UUID> locked = plugin.getTargetLockList();
        Location loc = entity.getLocation();

        Player best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || !p.isValid()) continue;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (!p.getWorld().equals(entity.getWorld())) continue;

            if (!locked.isEmpty() && !locked.contains(p.getUniqueId())) {
                continue;
            }

            double dSq = p.getLocation().distanceSquared(loc);
            if (bestDistSq > dSq) {
                bestDistSq = dSq;
                best = p;
            }
        }
        return best;
    }

    private Location findSafeTeleportNear(Location targetLoc) {
        World world = Objects.requireNonNull(targetLoc.getWorld());
        Location candidate = targetLoc.clone().add(2.0, 0.0, 2.0);
        int highestY = world.getHighestBlockYAt(candidate);
        candidate.setY(highestY + 1.0);
        return candidate;
    }

    private void tunnelThroughBlocks(Player target) {
        Location bossLoc = entity.getLocation();
        Vector direction = target.getLocation().toVector().subtract(bossLoc.toVector());
        if (0.001 > direction.lengthSquared()) return;
        direction.normalize();

        World world = entity.getWorld();
        boolean brokeAny = false;

        Location center = bossLoc.clone().add(direction.clone().multiply(1.3));
        for (int x = -1; 1 >= x; x++) {
            for (int y = 0; 2 >= y; y++) {
                for (int z = -1; 1 >= z; z++) {
                    Block block = world.getBlockAt(
                            center.getBlockX() + x,
                            center.getBlockY() + y,
                            center.getBlockZ() + z
                    );
                    if (isBreakableByBoss(block)) {
                        world.spawnParticle(Particle.BLOCK, block.getLocation().add(0.5, 0.5, 0.5),
                                6, 0.25, 0.25, 0.25, block.getBlockData());
                        block.setType(Material.AIR, false);
                        brokeAny = true;
                    }
                }
            }
        }

        if (brokeAny && tickCounter % 4 == 0) {
            world.playSound(bossLoc, Sound.BLOCK_GLASS_BREAK, 0.8f, 0.75f);
        }
    }

    private boolean isBreakableByBoss(Block block) {
        Material type = block.getType();
        if (type.isAir() || block.isLiquid()) return false;
        return switch (type) {
            case BEDROCK, BARRIER, COMMAND_BLOCK, CHAIN_COMMAND_BLOCK, REPEATING_COMMAND_BLOCK,
                 END_PORTAL, END_PORTAL_FRAME, END_GATEWAY, NETHER_PORTAL, STRUCTURE_BLOCK, JIGSAW, LIGHT -> false;
            default -> true;
        };
    }

    private void executePhaseAttack(Player target, double distance) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int activeMovePhase = phase;

        if (phase > 1 && 0.15 > rng.nextDouble()) {
            activeMovePhase = rng.nextInt(1, phase);
        }

        if (activeMovePhase == 1) {
            abilityCooldown = 48;
            int roll = rng.nextInt(5);
            switch (roll) {
                case 0 -> attackComboCritOut(target, distance);
                case 1 -> attackTridentStrike(target);
                case 2 -> attackCobwebShockwave(target, distance);
                case 3 -> attackCryoRailgunBeam(target);
                default -> attackCryoShatterVolley(target);
            }
        } else if (activeMovePhase == 2) {
            abilityCooldown = 40;
            int roll = rng.nextInt(5);
            switch (roll) {
                case 0 -> attackCrossbowBarrage(target);
                case 1 -> attackPermafrostSpikes(target);
                case 2 -> attackGlacialPrison(target);
                case 3 -> attackCryoNova(target);
                default -> attackGlacialTetherPull(target);
            }
        } else {
            abilityCooldown = 36;
            int roll = rng.nextInt(3);
            switch (roll) {
                case 0 -> startMaceSlam(target);
                case 1 -> attackBlinkBackstab(target);
                default -> attackHailstormMeteor(target);
            }
        }
    }

    // =========================================================================
    // MOVE 1: MASTER GUMBO COMBO CRIT OUT (NERFED ~40%)
    // =========================================================================
    private void attackComboCritOut(Player target, double distance) {
        if (distance > 6.5) {
            Vector leap = target.getLocation().toVector().subtract(entity.getLocation().toVector()).normalize().multiply(1.0);
            leap.setY(0.32);
            entity.setVelocity(leap);
        }
        World world = entity.getWorld();
        for (int i = 0; 3 > i; i++) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!isValid() || !target.isOnline() || target.isDead()) return;
                if (6.5 >= entity.getLocation().distance(target.getLocation())) {
                    entity.swingMainHand();
                    Location hitLoc = target.getLocation().add(0, 1.1, 0);
                    world.spawnParticle(Particle.CRIT, hitLoc, 16, 0.4, 0.5, 0.4, 0.2);
                    world.spawnParticle(Particle.SWEEP_ATTACK, hitLoc, 2, 0.3, 0.3, 0.3, 0.0);
                    world.playSound(hitLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1.2f, 1.1f);
                    target.setVelocity(new Vector(0, 0.28, 0));
                    dealBalancedAbilityDamage(target, 9.5, 2.5, phase, false);
                }
            }, i * 5L);
        }
    }

    // =========================================================================
    // MOVE 2: TRIDENT STRIKE (NERFED ~40%)
    // =========================================================================
    private void attackTridentStrike(Player target) {
        Location eye = entity.getEyeLocation();
        Vector dir = target.getEyeLocation().toVector().subtract(eye.toVector()).normalize().multiply(2.0);

        Trident trident = entity.launchProjectile(Trident.class, dir);
        trident.getPersistentDataContainer().set(PROJECTILE_KEY, PersistentDataType.BYTE, (byte) 1);
        trident.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);

        entity.swingMainHand();
        entity.getWorld().playSound(eye, Sound.ITEM_TRIDENT_THROW, 1.3f, 0.85f);
        entity.getWorld().spawnParticle(Particle.SNOWFLAKE, eye, 20, 0.4, 0.4, 0.4, 0.08);
    }

    // =========================================================================
    // MOVE 3: COBWEB TRAP + EXPLOSIVE SHOCKWAVE (NERFED ~40%)
    // =========================================================================
    private void attackCobwebShockwave(Player target, double distance) {
        World world = entity.getWorld();
        Location tLoc = target.getLocation();

        if (18.0 >= distance) {
            List<Block> placedWebs = new ArrayList<>();
            for (int x = -1; 1 >= x; x++) {
                for (int z = -1; 1 >= z; z++) {
                    Block b = tLoc.clone().add(x, 0, z).getBlock();
                    if (b.getType().isAir()) {
                        b.setType(Material.COBWEB, false);
                        placedWebs.add(b);
                    }
                }
            }
            world.playSound(tLoc, Sound.ENTITY_SPIDER_AMBIENT, 1.2f, 0.7f);

            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Block b : placedWebs) {
                    if (b.getType() == Material.COBWEB) b.setType(Material.AIR, false);
                }
            }, 60L);
        }

        Location center = entity.getLocation().add(0, 1.0, 0);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 1.1f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 1);
        world.spawnParticle(Particle.SNOWFLAKE, center, 50, 2.5, 0.8, 2.5, 0.2);

        for (Entity nearby : entity.getNearbyEntities(7.0, 4.0, 7.0)) {
            if (nearby instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                Vector push = p.getLocation().toVector().subtract(center.toVector());
                if (0.01 > push.lengthSquared()) push = new Vector(0, 0.55, 0);
                else push.normalize().multiply(1.25).setY(0.5);
                p.setVelocity(push);
                dealBalancedAbilityDamage(p, 20.0, 4.5, phase, false);
            }
        }
    }

    // =========================================================================
    // MOVE 4: CRYO RAILGUN BEAM (LONG-RANGE PIERCING LASER, NERFED ~40%)
    // =========================================================================
    private void attackCryoRailgunBeam(Player target) {
        Location start = entity.getEyeLocation();
        Vector dir = target.getEyeLocation().toVector().subtract(start.toVector()).normalize();
        World world = entity.getWorld();

        world.playSound(start, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.2f, 1.5f);
        Location end = start.clone().add(dir.clone().multiply(38.0));
        drawBeam(world, start, end, new Particle.DustOptions(Color.fromRGB(0, 235, 255), 1.6f), 0.5);

        for (double d = 1.0; 38.0 >= d; d += 1.0) {
            Location point = start.clone().add(dir.clone().multiply(d));
            world.spawnParticle(Particle.END_ROD, point, 1, 0.05, 0.05, 0.05, 0.0);
            for (Entity e : world.getNearbyEntities(point, 1.3, 1.3, 1.3)) {
                if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                    dealBalancedAbilityDamage(p, 22.0, 5.0, phase, false);
                    p.setFreezeTicks(150);
                }
            }
        }
    }

    // =========================================================================
    // NEW MOVE 5: CRYO SHATTER VOLLEY (5-WAY RANGED ICE FAN)
    // =========================================================================
    private void attackCryoShatterVolley(Player target) {
        Location eye = entity.getEyeLocation();
        Vector baseDir = target.getEyeLocation().toVector().subtract(eye.toVector()).normalize();
        World world = entity.getWorld();

        world.playSound(eye, Sound.BLOCK_GLASS_BREAK, 1.3f, 1.4f);
        for (int angleDeg = -20; 20 >= angleDeg; angleDeg += 10) {
            double rad = Math.toRadians(angleDeg);
            Vector rotated = baseDir.clone().rotateAroundY(rad).multiply(1.85);
            Snowball shard = entity.launchProjectile(Snowball.class, rotated);
            shard.getPersistentDataContainer().set(PROJECTILE_KEY, PersistentDataType.BYTE, (byte) 3);
        }
    }

    // =========================================================================
    // MOVE 6: RAPID EXPLOSIVE CROSSBOW BARRAGE (NERFED ~40%)
    // =========================================================================
    private void attackCrossbowBarrage(Player target) {
        World world = entity.getWorld();
        world.playSound(entity.getLocation(), Sound.ITEM_CROSSBOW_QUICK_CHARGE_3, 1.3f, 1.1f);

        for (int i = 0; 6 > i; i++) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!isValid() || !target.isOnline() || target.isDead()) return;
                Location eye = entity.getEyeLocation();
                Vector spread = new Vector(
                        ThreadLocalRandom.current().nextDouble(-0.08, 0.08),
                        ThreadLocalRandom.current().nextDouble(-0.05, 0.05),
                        ThreadLocalRandom.current().nextDouble(-0.08, 0.08)
                );
                Vector dir = target.getEyeLocation().toVector().subtract(eye.toVector()).normalize().add(spread).multiply(2.2);
                Arrow bolt = entity.launchProjectile(Arrow.class, dir);
                bolt.getPersistentDataContainer().set(PROJECTILE_KEY, PersistentDataType.BYTE, (byte) 2);
                bolt.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                world.playSound(eye, Sound.ITEM_CROSSBOW_SHOOT, 1.1f, 1.2f);
                world.spawnParticle(Particle.CRIT, eye, 8, 0.2, 0.2, 0.2, 0.1);
            }, i * 3L);
        }
    }

    // =========================================================================
    // NEW MOVE 7: GLACIAL TETHER PULL (RANGED BEAM GRAPPLE)
    // =========================================================================
    private void attackGlacialTetherPull(Player target) {
        Location start = entity.getEyeLocation();
        Location end = target.getEyeLocation();
        World world = entity.getWorld();

        drawBeam(world, start, end, new Particle.DustOptions(Color.fromRGB(130, 240, 255), 1.5f), 0.45);
        world.playSound(start, Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.4f, 0.6f);

        Vector pull = start.toVector().subtract(end.toVector()).normalize().multiply(1.35).setY(0.42);
        target.setVelocity(pull);
        dealBalancedAbilityDamage(target, 18.0, 4.0, phase, false);
    }

    // =========================================================================
    // MOVE 8: PERMAFROST SPIKES (NERFED ~40%)
    // =========================================================================
    private void attackPermafrostSpikes(Player target) {
        Location start = entity.getLocation();
        Vector dir = target.getLocation().toVector().subtract(start.toVector()).setY(0).normalize();
        World world = entity.getWorld();

        for (int step = 2; 18 >= step; step += 2) {
            final int dist = step;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!isValid()) return;
                Location spikeLoc = start.clone().add(dir.clone().multiply(dist));
                int y = world.getHighestBlockYAt(spikeLoc);
                spikeLoc.setY(y + 1.0);

                world.spawnParticle(Particle.BLOCK, spikeLoc, 22, 0.4, 0.8, 0.4, Material.PACKED_ICE.createBlockData());
                world.spawnParticle(Particle.SNOWFLAKE, spikeLoc.clone().add(0, 1, 0), 14, 0.3, 0.8, 0.3, 0.1);
                world.playSound(spikeLoc, Sound.BLOCK_GLASS_BREAK, 1.0f, 0.7f);

                for (Entity e : world.getNearbyEntities(spikeLoc, 1.6, 2.2, 1.6)) {
                    if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                        p.setVelocity(new Vector(0, 0.65, 0));
                        dealBalancedAbilityDamage(p, 21.0, 4.5, phase, false);
                    }
                }
            }, step / 2L);
        }
    }

    // =========================================================================
    // MOVE 9: GLACIAL PRISON + CRYO NOVA (NERFED ~40%)
    // =========================================================================
    private void attackGlacialPrison(Player target) {
        Location center = target.getLocation().getBlock().getLocation();
        World world = entity.getWorld();
        List<Block> cageBlocks = new ArrayList<>();

        for (int x = -1; 1 >= x; x++) {
            for (int y = 0; 2 >= y; y++) {
                for (int z = -1; 1 >= z; z++) {
                    if (Math.abs(x) == 1 || Math.abs(z) == 1 || y == 2) {
                        Block b = center.clone().add(x, y, z).getBlock();
                        if (b.getType().isAir()) {
                            b.setType(Material.PACKED_ICE, false);
                            cageBlocks.add(b);
                        }
                    }
                }
            }
        }

        world.playSound(center, Sound.BLOCK_GLASS_PLACE, 1.4f, 0.5f);
        world.spawnParticle(Particle.SNOWFLAKE, center.clone().add(0.5, 1.0, 0.5), 35, 1.2, 1.2, 1.2, 0.05);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Block b : cageBlocks) {
                if (b.getType() == Material.PACKED_ICE) {
                    b.setType(Material.AIR, false);
                }
            }
            world.playSound(center, Sound.BLOCK_GLASS_BREAK, 1.5f, 0.6f);
            world.spawnParticle(Particle.EXPLOSION, center.clone().add(0.5, 1.0, 0.5), 2);
            for (Entity e : world.getNearbyEntities(center.clone().add(0.5, 1.0, 0.5), 2.2, 2.2, 2.2)) {
                if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                    dealBalancedAbilityDamage(p, 21.0, 4.5, phase, false);
                }
            }
        }, 40L);
    }

    private void attackCryoNova(Player target) {
        Location center = entity.getLocation().add(0, 0.8, 0);
        World world = entity.getWorld();

        world.playSound(center, Sound.ENTITY_BREEZE_CHARGE, 1.4f, 0.7f);
        world.spawnParticle(Particle.END_ROD, center, 28, 0.5, 0.5, 0.5, 0.15);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!isValid()) return;
            Location novaLoc = entity.getLocation().add(0, 0.8, 0);
            world.playSound(novaLoc, Sound.ENTITY_GENERIC_EXPLODE, 1.4f, 0.8f);
            world.playSound(novaLoc, Sound.BLOCK_GLASS_BREAK, 1.4f, 0.5f);

            for (int deg = 0; 360 > deg; deg += 10) {
                double rad = Math.toRadians(deg);
                for (double r = 2.0; 9.0 >= r; r += 2.0) {
                    Location pLoc = novaLoc.clone().add(Math.cos(rad) * r, 0.2, Math.sin(rad) * r);
                    world.spawnParticle(Particle.SNOWFLAKE, pLoc, 2, 0.1, 0.1, 0.1, 0.02);
                }
            }

            for (Entity e : entity.getNearbyEntities(9.0, 4.0, 9.0)) {
                if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                    Vector push = p.getLocation().toVector().subtract(novaLoc.toVector());
                    if (0.01 > push.lengthSquared()) push = new Vector(0, 0.55, 0);
                    else push.normalize().multiply(1.3).setY(0.45);
                    p.setVelocity(push);
                    dealBalancedAbilityDamage(p, 24.0, 5.0, phase, false);
                }
            }
        }, 12L);
    }

    // =========================================================================
    // MOVE 10: BLINK BACKSTAB, HAILSTORM METEORS & AERIAL MACE SLAM
    // =========================================================================
    private void attackBlinkBackstab(Player target) {
        World world = entity.getWorld();
        Location oldLoc = entity.getLocation();
        Vector behind = target.getLocation().getDirection().setY(0).normalize().multiply(-2.2);
        Location backLoc = target.getLocation().clone().add(behind);
        backLoc.setDirection(target.getLocation().toVector().subtract(backLoc.toVector()));

        world.spawnParticle(Particle.SNOWFLAKE, oldLoc.add(0, 1, 0), 25, 0.4, 0.8, 0.4, 0.1);
        world.playSound(oldLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.1f, 1.3f);

        if (backLoc.getBlock().getType().isAir() && backLoc.clone().add(0, 1, 0).getBlock().getType().isAir()) {
            entity.teleport(backLoc);
        }

        entity.swingMainHand();
        world.playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.3f, 0.8f);
        world.spawnParticle(Particle.CRIT, target.getLocation().add(0, 1.1, 0), 25, 0.4, 0.5, 0.4, 0.25);
        dealBalancedAbilityDamage(target, 25.0, 5.5, phase, false);
    }

    private void attackHailstormMeteor(Player target) {
        World world = entity.getWorld();
        Location base = target.getLocation();

        for (int i = 0; 4 > i; i++) {
            double ox = ThreadLocalRandom.current().nextDouble(-5.5, 5.5);
            double oz = ThreadLocalRandom.current().nextDouble(-5.5, 5.5);
            Location impact = base.clone().add(ox, 0, oz);
            impact.setY(world.getHighestBlockYAt(impact) + 1.0);
            Location sky = impact.clone().add(0, 14.0, 0);

            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!isValid()) return;
                drawBeam(world, sky, impact, new Particle.DustOptions(Color.AQUA, 1.8f), 0.6);
                world.playSound(impact, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 1.0f);
                world.spawnParticle(Particle.EXPLOSION, impact, 2);
                world.spawnParticle(Particle.SNOWFLAKE, impact, 45, 2.0, 0.6, 2.0, 0.15);

                for (Entity e : world.getNearbyEntities(impact, 3.2, 3.2, 3.2)) {
                    if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                        dealBalancedAbilityDamage(p, 22.0, 5.0, phase, false);
                    }
                }
            }, i * 6L);
        }
    }

    private void startMaceSlam(Player target) {
        performingMaceSlam = true;
        slamAirTicks = 0;
        slamTargetId = target.getUniqueId();

        entity.setVelocity(new Vector(0, 1.65, 0));
        entity.getWorld().playSound(entity.getLocation(), Sound.ITEM_MACE_SMASH_AIR, 1.3f, 0.9f);
        entity.getWorld().spawnParticle(Particle.CLOUD, entity.getLocation(), 25, 0.6, 0.3, 0.6, 0.1);
    }

    private void handleMaceSlamSequence(Player fallbackTarget) {
        slamAirTicks++;
        Player slamTarget = (slamTargetId != null) ? Bukkit.getPlayer(slamTargetId) : null;
        if (slamTarget == null || !slamTarget.isOnline() || slamTarget.isDead()) {
            slamTarget = fallbackTarget;
        }

        if (slamAirTicks == 10) {
            Location aerialLoc = slamTarget.getLocation().clone().add(0, 7.5, 0);
            for (int y = 0; 2 >= y; y++) {
                Block b = aerialLoc.clone().add(0, y, 0).getBlock();
                if (isBreakableByBoss(b)) b.setType(Material.AIR, false);
            }
            entity.teleport(aerialLoc);
            entity.setVelocity(new Vector(0, -2.6, 0));
            entity.getWorld().playSound(aerialLoc, Sound.ENTITY_BREEZE_JUMP, 1.3f, 0.6f);
        } else if (slamAirTicks > 10) {
            entity.setVelocity(new Vector(0, -2.6, 0));
            if (entity.isOnGround() || slamAirTicks >= 26) {
                executeMaceSlamImpact();
                performingMaceSlam = false;
                abilityCooldown = 45;
            }
        }
    }

       private void executeMaceSlamImpact() {
        Location impact = entity.getLocation();
        World world = entity.getWorld();

        world.playSound(impact, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.5f, 0.85f);
        world.playSound(impact, Sound.BLOCK_GLASS_BREAK, 1.4f, 0.65f);
        world.spawnParticle(Particle.EXPLOSION_EMITTER, impact, 1);
        world.spawnParticle(Particle.SNOWFLAKE, impact.clone().add(0, 0.5, 0), 80, 3.5, 0.6, 3.5, 0.15);

        for (Entity nearby : entity.getNearbyEntities(6.5, 4.5, 6.5)) {
            if (!(nearby instanceof Player victim)) continue;
            if (victim.getGameMode() == GameMode.CREATIVE || victim.getGameMode() == GameMode.SPECTATOR) continue;

            dealBalancedAbilityDamage(victim, 26.0, 5.5, phase, false);

            Vector knock = victim.getLocation().toVector().subtract(impact.toVector());
            if (0.01 > knock.lengthSquared()) {
                knock = new Vector(0, 0.45, 0);
            } else {
                knock.normalize().multiply(0.65).setY(0.45);
            }
            victim.setVelocity(knock);

            plugin.armLandingFreeze(victim.getUniqueId());
            victim.sendActionBar(Component.text("❄ MACE SLAM! You will freeze on impact!", NamedTextColor.AQUA));
        }
    }

    // =========================================================================
    // RARE PHASE 3 ULTIMATE (20% CHANCE): ABSOLUTE ZERO: EXTINCTION (1-SHOT)
    // =========================================================================
    private void startExtinctionUltimate() {
        chargingExtinction = true;
        extinctionTicks = 0;
        setHorizontalFlightPose(false);
        entity.setGravity(false);
        entity.setVelocity(new Vector(0, 0.35, 0));

        Bukkit.broadcast(Component.text("⚠ [ABSOLUTE ZERO: EXTINCTION] Escape 13 blocks from CryoTerminator in 2.5s!", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD));
        entity.getWorld().playSound(entity.getLocation(), Sound.ENTITY_WITHER_SPAWN, 1.6f, 0.5f);
    }

    private void handleExtinctionCharge() {
        extinctionTicks++;
        Location center = entity.getLocation().add(0, 1.0, 0);
        World world = entity.getWorld();

        if (extinctionTicks > 8) {
            entity.setVelocity(new Vector(0, 0, 0));
        }

        double radius = Math.max(1.0, 13.0 * (1.0 - (extinctionTicks / 50.0)));
        Particle.DustOptions purpleRing = new Particle.DustOptions(Color.fromRGB(210, 80, 255), 1.6f);
        for (int deg = 0; 360 > deg; deg += 15) {
            double rad = Math.toRadians(deg);
            Location ringPt = center.clone().add(Math.cos(rad) * radius, 0.0, Math.sin(rad) * radius);
            world.spawnParticle(Particle.DUST, ringPt, 1, 0, 0, 0, purpleRing);
        }

        if (extinctionTicks >= 50) {
            chargingExtinction = false;
            entity.setGravity(true);

            world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 2.0f, 0.5f);
            world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 2.0f, 0.5f);
            world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 4, 2.0, 2.0, 2.0, 0.0);
            world.spawnParticle(Particle.SNOWFLAKE, center, 150, 6.0, 3.0, 6.0, 0.25);

            for (Entity e : entity.getNearbyEntities(13.0, 13.0, 13.0)) {
                if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                    dealBalancedAbilityDamage(p, 999.0, 999.0, phase, true);
                }
            }
        }
    }

    // =========================================================================
    // RESISTANCE-255-PIERCING DAMAGE HELPER & PHASE CAPS
    // =========================================================================
    public static void drawBeam(World world, Location start, Location end, Particle.DustOptions options, double step) {
        Vector diff = end.toVector().subtract(start.toVector());
        double length = diff.length();
        if (0.05 > length) return;
        Vector dir = diff.normalize();
        for (double d = 0.0; length >= d; d += step) {
            Location pt = start.clone().add(dir.clone().multiply(d));
            world.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, options);
        }
    }

    public static void dealBalancedAbilityDamage(Player victim, double rawDamage, double guaranteedFloorDamage, int phase, boolean isOneShotUltimate) {
        if (isOneShotUltimate) {
            victim.damage(rawDamage);
            if (!victim.isDead() && victim.getHealth() > 0.0) {
                victim.setHealth(0.0);
            }
            return;
        }

        UUID id = victim.getUniqueId();
        long now = System.currentTimeMillis();
        long windowStart = lastBurstWindowStart.getOrDefault(id, 0L);

        if (now - windowStart > 1500L) {
            lastBurstWindowStart.put(id, now);
            windowDamageTaken.put(id, 0.0);
        }

        double alreadyTaken = windowDamageTaken.getOrDefault(id, 0.0);
        // Phase 1 max 5 hearts (10 HP), Phase 2 max 7 hearts (14 HP), Phase 3 max 8 hearts (16 HP)
        double maxWindowLoss = (phase == 1) ? 10.0 : (phase == 2 ? 14.0 : 16.0);
        double remainingBudget = maxWindowLoss - alreadyTaken;
        if (0.25 >= remainingBudget) {
            return;
        }

        double beforeHp = victim.getHealth();
        victim.damage(rawDamage);
        double afterRawHp = victim.getHealth();
        double actualLost = beforeHp - afterRawHp;

        // Bypass Resistance 255 / high potion resistance so the floor damage always applies
        double targetLoss = Math.min(remainingBudget, Math.max(actualLost, guaranteedFloorDamage));
        if (targetLoss > actualLost) {
            double finalHp = Math.max(0.0, beforeHp - targetLoss);
            victim.setHealth(finalHp);
            actualLost = beforeHp - victim.getHealth();
        } else if (actualLost > remainingBudget) {
            victim.setHealth(Math.max(1.0, beforeHp - remainingBudget));
            actualLost = remainingBudget;
        }

        windowDamageTaken.put(id, alreadyTaken + Math.max(0.0, actualLost));
    }

    public boolean isSpawnAnimating() {
        return spawnAnimTicks > 0;
    }

    public boolean isShieldedByWardens() {
        return shieldedByWardens;
    }

    public int getPhase() {
        return phase;
    }

    public void recordDamage(UUID playerId, double amount) {
        damageMap.merge(playerId, amount, Double::sum);
    }

    public Map<UUID, Double> getDamageMap() {
        return Collections.unmodifiableMap(damageMap);
    }

    public boolean isValid() {
        return entity != null && entity.isValid() && !entity.isDead();
    }

    public WitherSkeleton getEntity() {
        return entity;
    }

    public void cleanupBar() {
        bossBar.removeAll();
    }

    public void cleanupWardens() {
        for (Warden w : healingWardens) {
            if (w != null && !w.isDead()) {
                w.remove();
            }
        }
        healingWardens.clear();
    }

    public void removeSilently() {
        cleanupBar();
        cleanupWardens();
        if (entity != null && !entity.isDead()) {
            entity.remove();
        }
    }
}
