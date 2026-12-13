package spellmob.goal;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import spellmob.capability.CancelReason;
import spellmob.capability.ISpellCaster;
import spellmob.capability.SpellCasterCapability;
import spellmob.data.SpellCastDefinition;
import spellmob.util.TargetResolver;

/**
 * One goal that owns a priority group of spells and picks between them by {@code weight}.
 *
 * <p>{@link CastSpellGoal} registers one goal per spell, and vanilla runs the first goal whose
 * {@code canUse()} returns true in insertion order. That makes "same priority, several spells"
 * effectively mean "the first one in the file always wins". When at least two entries of the same
 * priority declare {@code weight}, this goal replaces them: every ready entry joins a weighted
 * draw, and only the winner starts a cast.</p>
 *
 * <p>Entries without {@code weight} take part with weight 1 so that an explicit
 * {@code "weight": 3} simply makes that spell three times as likely as its siblings, and
 * {@code "weight": 0} excludes an entry without deleting it.</p>
 */
public final class WeightedCastGoal extends Goal {

    private final Mob mob;
    private final List<SpellCastDefinition> definitions;
    private final int checkInterval;

    private int nextCheckTick;
    private boolean lastResult;
    private boolean started;
    private @Nullable SpellCastDefinition chosen;
    private @Nullable LivingEntity plannedTarget;
    private @Nullable Vec3 plannedPosition;

    /**
     * @param mob         the caster
     * @param definitions at least two spells that share one priority
     */
    public WeightedCastGoal(Mob mob, List<SpellCastDefinition> definitions) {
        this.mob = mob;
        this.definitions = List.copyOf(definitions);
        this.checkInterval = definitions.stream()
                .mapToInt(SpellCastDefinition::checkInterval)
                .min()
                .orElse(1);
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    /** @return the mob this goal belongs to */
    public Mob mob() {
        return this.mob;
    }

    /** @return the spells this goal chooses between */
    public List<SpellCastDefinition> definitions() {
        return this.definitions;
    }

    @Override
    public boolean canUse() {
        if (this.mob.level().isClientSide()) {
            return false;
        }
        if (this.mob.tickCount < this.nextCheckTick) {
            return this.lastResult;
        }
        this.nextCheckTick = this.mob.tickCount + this.checkInterval;
        this.lastResult = this.evaluate();
        return this.lastResult;
    }

    private boolean evaluate() {
        this.chosen = null;
        this.plannedTarget = null;
        this.plannedPosition = null;
        ISpellCaster caster = caster();
        if (caster == null) {
            return false;
        }
        List<SpellCastDefinition> ready = new ArrayList<>(this.definitions.size());
        List<TargetResolver.Resolved> targets = new ArrayList<>(this.definitions.size());
        for (SpellCastDefinition definition : this.definitions) {
            if (definition.drawWeight() <= 0 || !caster.isReady(definition)) {
                continue;
            }
            TargetResolver.Resolved resolved = TargetResolver.resolve(this.mob, definition, null);
            if (resolved == null || !definition.conditions().test(this.mob, resolved.entity())) {
                continue;
            }
            ready.add(definition);
            targets.add(resolved);
        }
        if (ready.isEmpty()) {
            return false;
        }
        int index = pickIndex(ready);
        if (index < 0) {
            return false;
        }
        this.chosen = ready.get(index);
        this.plannedTarget = targets.get(index).entity();
        this.plannedPosition = targets.get(index).position();
        return true;
    }

    private int pickIndex(List<SpellCastDefinition> ready) {
        int total = 0;
        for (SpellCastDefinition definition : ready) {
            total += Math.max(0, definition.drawWeight());
        }
        if (total <= 0) {
            return -1;
        }
        int roll = this.mob.getRandom().nextInt(total);
        for (int i = 0; i < ready.size(); i++) {
            roll -= Math.max(0, ready.get(i).drawWeight());
            if (roll < 0) {
                return i;
            }
        }
        return ready.size() - 1;
    }

    @Override
    public void start() {
        ISpellCaster caster = caster();
        SpellCastDefinition definition = this.chosen;
        if (caster == null || definition == null) {
            this.started = false;
            return;
        }
        this.started = caster.start(definition, this.plannedTarget, this.plannedPosition);
    }

    @Override
    public boolean canContinueToUse() {
        ISpellCaster caster = caster();
        return this.started && caster != null && this.chosen != null && caster.isCasting(this.chosen);
    }

    @Override
    public void tick() {
        // Cast progression happens in ISpellCaster#tick; the goal only keeps the flags.
    }

    @Override
    public boolean isInterruptable() {
        return !this.started;
    }

    @Override
    public void stop() {
        ISpellCaster caster = caster();
        if (this.started && caster != null && this.chosen != null && caster.isCasting(this.chosen)) {
            caster.cancel(CancelReason.GOAL_STOPPED);
        }
        this.started = false;
        this.chosen = null;
        this.plannedTarget = null;
        this.plannedPosition = null;
        this.lastResult = false;
        // Same reasoning as CastSpellGoal: a failed chance roll must not re-roll every tick.
        this.nextCheckTick = this.mob.tickCount + this.checkInterval;
    }

    private @Nullable ISpellCaster caster() {
        return this.mob.getCapability(SpellCasterCapability.capability()).orElse(null);
    }
}
