package dev.cryo.terminator;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class CryoTerminatorPlugin extends JavaPlugin {

    private final Map<UUID, TerminatorBoss> activeBosses = new ConcurrentHashMap<>();
    private final Set<UUID> targetLockList = ConcurrentHashMap.newKeySet();

    // Players armed to freeze the instant they touch the ground
    private final Set<UUID> pendingLandingFreeze = ConcurrentHashMap.newKeySet();
    // Players currently frozen -> timestamp (ms) when freeze expires
    private final Map<UUID, Long> frozenPlayers = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        TerminatorCommand commandHandler = new TerminatorCommand(this);
        Objects.requireNonNull(getCommand("terminator")).setExecutor(commandHandler);
        Objects.requireNonNull(getCommand("terminator")).setTabCompleter(commandHandler);

        Bukkit.getPluginManager().registerEvents(new TerminatorListener(this), this);

        // Main 1-tick AI & Freeze loop
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            // Tick bosses
            Iterator<Map.Entry<UUID, TerminatorBoss>> it = activeBosses.entrySet().iterator();
            while (it.hasNext()) {
                TerminatorBoss boss = it.next().getValue();
                if (!boss.isValid()) {
                    boss.cleanupBar();
                    it.remove();
                    continue;
                }
                boss.tick();
            }

            // Cleanup expired freezes
            long now = System.currentTimeMillis();
            frozenPlayers.entrySet().removeIf(entry -> now >= entry.getValue());
        }, 1L, 1L);
    }

    @Override
    public void onDisable() {
        clearAllBosses();
        pendingLandingFreeze.clear();
        frozenPlayers.clear();
    }

    public TerminatorBoss spawnBoss(Location location) {
        TerminatorBoss boss = new TerminatorBoss(this, location);
        activeBosses.put(boss.getEntity().getUniqueId(), boss);
        return boss;
    }

    public void clearAllBosses() {
        for (TerminatorBoss boss : activeBosses.values()) {
            boss.removeSilently();
        }
        activeBosses.clear();
    }

    public void unregisterBoss(UUID entityId) {
        TerminatorBoss boss = activeBosses.remove(entityId);
        if (boss != null) {
            boss.cleanupBar();
        }
    }

    public TerminatorBoss getBoss(Entity entity) {
        if (entity == null) return null;
        return activeBosses.get(entity.getUniqueId());
    }

    public boolean isBoss(Entity entity) {
        return entity != null && activeBosses.containsKey(entity.getUniqueId());
    }

    public Collection<TerminatorBoss> getActiveBosses() {
        return activeBosses.values();
    }

    public Set<UUID> getTargetLockList() {
        return targetLockList;
    }

    public void armLandingFreeze(UUID playerId) {
        pendingLandingFreeze.add(playerId);
    }

    public boolean consumeLandingFreeze(UUID playerId) {
        return pendingLandingFreeze.remove(playerId);
    }

    public void applyFreeze(UUID playerId, long durationMs) {
        frozenPlayers.put(playerId, System.currentTimeMillis() + durationMs);
    }

    public boolean isFrozen(UUID playerId) {
        Long until = frozenPlayers.get(playerId);
        if (until == null) return false;
        if (System.currentTimeMillis() >= until) {
            frozenPlayers.remove(playerId);
            return false;
        }
        return true;
    }
}
