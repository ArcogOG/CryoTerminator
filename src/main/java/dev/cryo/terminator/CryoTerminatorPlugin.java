    public static void dealBalancedAbilityDamage(Player victim, double rawDamage, double guaranteedFloorDamage, int phase, boolean isOneShotUltimate) {
        if (victim == null || victim.isDead() || !victim.isValid()) return;

        if (isOneShotUltimate) {
            // Deal massive lethal damage cleanly without double-killing via setHealth(0)
            victim.damage(9999.0);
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
        double maxWindowLoss = (phase == 1) ? 10.0 : (phase == 2 ? 14.0 : 16.0);
        double remainingBudget = maxWindowLoss - alreadyTaken;
        if (0.25 >= remainingBudget) {
            return;
        }

        double beforeHp = victim.getHealth();
        victim.damage(rawDamage);
        if (victim.isDead()) {
            windowDamageTaken.put(id, maxWindowLoss);
            return;
        }

        double afterRawHp = victim.getHealth();
        double actualLost = beforeHp - afterRawHp;

        double targetLoss = Math.min(remainingBudget, Math.max(actualLost, guaranteedFloorDamage));
        if (targetLoss > actualLost) {
            double newHp = beforeHp - targetLoss;
            if (0.5 >= newHp) {
                // Trigger clean vanilla death instead of setHealth(0.0)
                victim.setHealth(0.5);
                victim.damage(100.0);
            } else {
                victim.setHealth(newHp);
            }
            actualLost = beforeHp - (victim.isDead() ? 0.0 : victim.getHealth());
        } else if (actualLost > remainingBudget) {
            victim.setHealth(Math.max(1.0, beforeHp - remainingBudget));
            actualLost = remainingBudget;
        }

        windowDamageTaken.put(id, alreadyTaken + Math.max(0.0, actualLost));
    }
