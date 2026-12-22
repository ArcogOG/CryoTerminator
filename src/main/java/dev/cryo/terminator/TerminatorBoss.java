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
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.*;

public class TerminatorBoss {

    public static final NamespacedKey PROJECTILE_KEY = new NamespacedKey("cryoterminator", "boss_projectile");

    private final CryoTerminatorPlugin plugin;
    private final WitherSkeleton entity;
    private final BossBar bossBar;
    private final Map<UUID, Double> damageMap = new HashMap<>();

    private int tickCounter = 0;
    private int phase = 1;
    private int maceSlamCooldown = 100;
    private boolean performingMaceSlam = false;
    private int slamAirTicks = 0;
    private UUID slamTargetId = null;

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

            if (skel.getAttribute(Attribute.FOLLOW_RANGE) != null) {
                skel.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(2048.0);
            }
            if (skel.getAttribute(Attribute.KNOCKBACK_RESISTANCE) != null) {
                skel.getAttribute(Attribute.KNOCKBACK_RESISTANCE).setBaseValue(0.85);
            }
            if (skel.getAttribute(Attribute.ATTACK_DAMAGE) != null) {
                skel.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(12.0);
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
        weapon.addUnsafeEnchantment(Enchantment.SHARPNESS, 4);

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
        Player target = acquireTarget();

        Location loc = entity.getLocation();
        World world = entity.getWorld();
        if (tickCounter % 2 == 0) {
            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 1.2, 0), phase == 1 ? 4 : 10, 0.4, 0.7, 0.4, 0.02);
            if (phase >= 2) {
                world.spawnParticle(Particle.DUST, loc.clone().add(0, 1.0, 0), 6, 0.45, 0.6, 0.45,
                        new Particle.DustOptions(Color.AQUA, 1.3f));
            }
        }

        if (target == null) return;
        entity.setTarget(target);

        if (performingMaceSlam) {
            handleMaceSlamSequence(target);
            return;
        }

        double distance = loc.distance(target.getLocation());

        if (distance >= 100.0) {
            Location tpLoc = findSafeTeleportNear(target.getLocation());
            world.playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.7f);
            world.spawnParticle(Particle.SNOWFLAKE, loc.clone().add(0, 1, 0), 30, 0.5, 1.0, 0.5, 0.1);
            entity.teleport(tpLoc);
            world.playSound(tpLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 1.2f);
            world.spawnParticle(Particle.SNOWFLAKE, tpLoc.clone().add(0, 1, 0), 30, 0.5, 1.0, 0.5, 0.1);
            return;
        }

        tunnelThroughBlocks(target);

        double dashSpeed = (phase == 1) ? 2.8 : (phase == 2 ? 3.1 : 3.25);
        int dashInterval = (phase == 1) ? 14 : (phase == 2 ? 9 : 8);

        if (tickCounter % dashInterval == 0 && distance > 2.2) {
            Vector dir = target.getLocation().toVector().subtract(loc.toVector());
            if (dir.lengthSquared() > 0.01) {
                dir.normalize().multiply(dashSpeed);
                if (target.getLocation().getY() > loc.getY() + 1.5) {
                    dir.setY(Math.min(0.85, Math.max(0.35, dir.getY())));
                } else {
                    dir.setY(Math.max(-0.4, Math.min(0.25, dir.getY())));
                }
                entity.setVelocity(dir);
                world.playSound(loc, Sound.ENTITY_BREEZE_SLIDE, 0.9f, 1.4f);
            }
        }

        if (phase >= 2 && tickCounter % 35 == 0 && distance > 5.0 && 60.0 > distance) {
            fireFrostBolt(target);
        }

        if (phase == 3) {
            if (maceSlamCooldown > 0) {
                maceSlamCooldown--;
            } else if (45.0 >= distance) {
                startMaceSlam(target);
            }
        }
    }

    private Location findSafeTeleportNear(Location targetLoc) {
        World world = Objects.requireNonNull(targetLoc.getWorld());
        Location best = targetLoc.clone();
        for (int i = 0; 10 > i; i++) {
            double offsetX = (Math.random() - 0.5) * 6.0;
            double offsetZ = (Math.random() - 0.5) * 6.0;
            Location candidate = targetLoc.clone().add(offsetX, 0, offsetZ);
            int highestY = world.getHighestBlockYAt(candidate);
            candidate.setY(highestY + 1);
            if (candidate.getBlock().getType().isAir() && candidate.clone().add(0, 1, 0).getBlock().getType().isAir()) {
                return candidate;
            }
        }
        return best;
    }

    private void updatePhaseAndBossBar() {
        double hp = Math.max(0.0, entity.getHealth());
        double ratio = Math.min(1.0, hp / 500.0);
        bossBar.setProgress(ratio);

        int newPhase;
        if (hp > 333.0) {
            newPhase = 1;
        } else if (hp > 166.0) {
            newPhase = 2;
        } else {
            newPhase = 3;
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

    private void fireFrostBolt(Player target) {
        Location eye = entity.getEyeLocation();
        Vector dir = target.getEyeLocation().toVector().subtract(eye.toVector()).normalize().multiply(1.9);

        Snowball bolt = entity.launchProjectile(Snowball.class, dir);
        bolt.getPersistentDataContainer().set(PROJECTILE_KEY, PersistentDataType.BYTE, (byte) 1);
        entity.getWorld().playSound(eye, Sound.ENTITY_SNOW_GOLEM_SHOOT, 1.0f, 0.6f);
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
                maceSlamCooldown = 110;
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

            victim.damage(14.0, entity);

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

    public void removeSilently() {
        cleanupBar();
        if (entity != null && !entity.isDead()) {
            entity.remove();
        }
    }
}
