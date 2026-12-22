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
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public class TerminatorBoss {

    public static final NamespacedKey PROJECTILE_KEY = new NamespacedKey("cryoterminator", "boss_projectile");
    public static final NamespacedKey WARDEN_KEY = new NamespacedKey("cryoterminator", "healing_warden");

    // Anti-oneshot combo protection: caps total ability burst per player every 1.5s
    private static final Map<UUID, Long> lastBurstWindowStart = new ConcurrentHashMap<>();
    private static final Map<UUID, Double> windowDamageTaken = new ConcurrentHashMap<>();

    private final CryoTerminatorPlugin plugin;
    private final WitherSkeleton entity;
    private final BossBar bossBar;
    private final Map<UUID, Double> damageMap = new HashMap<>();
    private final List<Warden> healingWardens = new ArrayList<>();

    private int tickCounter = 0;
    private int phase = 1;
    private boolean phase3Unlocked = false;
    private boolean wardenRitualTriggered = false;
    private boolean shieldedByWardens = false;

    private int outOfCombatTicks = 0;
    private boolean horizontalFlying = false;
    private int abilityCooldown = 45;
    private int ultimateCheckCooldown = 140;

    // Active sequence states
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
            skel.customName(Component.text("❄ CryoTerminator", NamedTextColor.AQUA, TextDecoration.BOLD));
            skel.setCustomNameVisible(true);

            if (skel.getAttribute(Attribute.MAX_HEALTH) != null) {
                skel.getAttribute(Attribute.MAX_HEALTH).setBaseValue(500.0);
            }
            skel.setHealth(500.0);

            // Normal combat movement speed so players can reliably trade melee hits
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
                skel.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(14.0);
            }

            equipIceGear(skel);
        });

        this.bossBar = Bukkit.createBossBar(
                "§b§l❄ CryoTerminator §7[Phase 1]",
                BarColor.BLUE,
                BarStyle.SEGMENTED_10
        );
        this.bossBar.setProgress(1.0);
    }

    private void equipIceGear(WitherSkeleton skel) {
        EntityEquipment eq = skel.getEquipment();
        if (eq == null) return;

        ItemStack helm = new ItemStack(Material.PACKED_ICE);
        ItemStack chest = createDyedArmor(Material.LEATHER_CHESTPLATE, Color.fromRGB(110, 225, 255));
        ItemStack legs = createDyedArmor(Material.LEATHER_LEGGINGS, Color.fromRGB(70, 195, 255));
        ItemStack boots = createDyedArmor(Material.LEATHER_BOOTS, Color.fromRGB(180, 245, 255));

        ItemStack weapon = new ItemStack(Material.DIAMOND_SWORD);
        weapon.addUnsafeEnchantment(Enchantment.SHARPNESS, 5);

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

    private ItemStack createDyedArmor(Material material, Color color) {
        ItemStack item = new ItemStack(material);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
            meta.setColor(color);
            meta.setUnbreakable(true);
            item.setItemMeta(meta);
        }
        return item;
    }

    public void tick() {
        if (!isValid()) return;
        tickCounter++;

        updatePhaseAndBossBar();

        // Phase 3 Dual-Warden Healing Ritual state
        if (shieldedByWardens) {
            handleWardenHealingRitual();
            return;
        }

        // Phase 3 Rare One-Shot Ultimate charge state
        if (chargingExtinction) {
            handleExtinctionCharge();
            return;
        }

        Player target = acquireTarget();
        Location loc = entity.getLocation();
        World world = entity.getWorld();

        // Ambient cryo aura
        if (tickCounter % 2 == 0) {
            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 1.2, 0), phase == 1 ? 4 : 9, 0.4, 0.7, 0.4, 0.02);
            if (phase >= 2) {
                world.spawnParticle(Particle.DUST, loc.clone().add(0, 1.0, 0), 5, 0.45, 0.6, 0.45,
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

        // Track if target is running/digging away (Master Gumbo 5-second escape timer)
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

        // Smart block breaking: ONLY if no direct path exists or the path is very long
        if (shouldBreakBlocksForPath(target, distance)) {
            tunnelThroughBlocks(target);
        }

        // Ability & Ultimate execution
        if (phase == 3) {
            if (ultimateCheckCooldown > 0) {
                ultimateCheckCooldown--;
            } else {
                ultimateCheckCooldown = 220; // Check every 11s
                if (ThreadLocalRandom.current().nextDouble() < 0.20) {
                    startExtinctionUltimate();
                    return;
                }
            }
        }

        if (abilityCooldown > 0) {
            abilityCooldown--;
        } else {
            executePhaseAttack(target, distance);
        }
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
        if (dir.lengthSquared() < 0.01) return;
        dir.normalize();

        // Face target horizontally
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

        // Permanent Phase 3 lock once HP drops to 166 or below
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

        // Each Warden heals 0.5% Max HP/sec (2.5 HP/sec = 0.125 HP/tick) and fires a green laser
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
