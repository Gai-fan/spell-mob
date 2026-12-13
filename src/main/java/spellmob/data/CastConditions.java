package spellmob.data;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.jetbrains.annotations.Nullable;

/**
 * Extra gates a cast has to pass before it may start.
 *
 * <p>{@code healthBelow} / {@code healthAbove} look at the caster, while the distance bounds look at
 * the chosen target. World and self gates are delegated to {@link WorldConditions} and
 * {@link SelfConditions}.</p>
 *
 * @param healthBelow        only cast while the caster is at or below this health fraction (1 = always)
 * @param healthAbove        only cast while the caster is at or above this health fraction (0 = always)
 * @param minTargetDistance  minimum distance to the target, in blocks
 * @param maxTargetDistance  maximum distance to the target, in blocks
 * @param world              gates that look at the level (time, weather, dimension ...)
 * @param self               gates that look at the caster (on fire, in water, frozen ...)
 */
public record CastConditions(double healthBelow, double healthAbove, double minTargetDistance,
                             double maxTargetDistance, WorldConditions world, SelfConditions self) {

    public static final CastConditions NONE = new CastConditions(1.0D, 0.0D, 0.0D, Double.MAX_VALUE,
            WorldConditions.NONE, SelfConditions.NONE);

    public CastConditions {
        healthBelow = Math.max(0.0D, Math.min(1.0D, healthBelow));
        healthAbove = Math.max(0.0D, Math.min(1.0D, healthAbove));
        minTargetDistance = Math.max(0.0D, minTargetDistance);
        maxTargetDistance = Math.max(minTargetDistance, maxTargetDistance);
        if (world == null) {
            world = WorldConditions.NONE;
        }
        if (self == null) {
            self = SelfConditions.NONE;
        }
    }

    /**
     * Tests the conditions against the current situation.
     *
     * @param caster the mob that wants to cast
     * @param target the resolved target, may be null for position spells
     * @return true when the cast may start
     */
    public boolean test(Mob caster, LivingEntity target) {
        float maxHealth = caster.getMaxHealth();
        float fraction = maxHealth <= 0.0F ? 0.0F : caster.getHealth() / maxHealth;
        if (fraction > healthBelow || fraction < healthAbove) {
            return false;
        }
        if (!self.test(caster)) {
            return false;
        }
        if (caster.level() instanceof ServerLevel level && !world.test(level)) {
            return false;
        }
        if (target != null) {
            double distance = Math.sqrt(caster.distanceToSqr(target));
            return distance >= minTargetDistance && distance <= maxTargetDistance;
        }
        return true;
    }

    /**
     * Explains the first gate that would reject the cast, used by {@code /spellmob why}.
     *
     * @param caster the mob that wants to cast
     * @param target the resolved target, may be null
     * @return a short reason, or null when every gate passes
     */
    public @Nullable String explain(Mob caster, @Nullable LivingEntity target) {
        float maxHealth = caster.getMaxHealth();
        float fraction = maxHealth <= 0.0F ? 0.0F : caster.getHealth() / maxHealth;
        if (fraction > healthBelow) {
            return String.format(java.util.Locale.ROOT, "health %.2f is above healthBelow %.2f", fraction, healthBelow);
        }
        if (fraction < healthAbove) {
            return String.format(java.util.Locale.ROOT, "health %.2f is below healthAbove %.2f", fraction, healthAbove);
        }
        String selfFailure = self.explain(caster);
        if (selfFailure != null) {
            return selfFailure;
        }
        if (caster.level() instanceof ServerLevel level && !world.test(level)) {
            return "world conditions not met";
        }
        if (target != null) {
            double distance = Math.sqrt(caster.distanceToSqr(target));
            if (distance < minTargetDistance) {
                return String.format(java.util.Locale.ROOT, "target is %.1f blocks away, closer than %.1f", distance, minTargetDistance);
            }
            if (distance > maxTargetDistance) {
                return String.format(java.util.Locale.ROOT, "target is %.1f blocks away, farther than %.1f", distance, maxTargetDistance);
            }
        }
        return null;
    }
}
