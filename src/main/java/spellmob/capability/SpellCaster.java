package spellmob.capability;

import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import spellmob.boss.PhaseShow;
import spellmob.casting.MobCast;
import spellmob.config.SpellMobConfig;
import spellmob.data.SpellCastDefinition;
import spellmob.data.SpellCasterRegistry;
import spellmob.data.SpellCasterRules;
import spellmob.goal.CastGoalSync;
import spellmob.learning.LearnedSpells;
import spellmob.presentation.CastProgressBar;
import spellmob.presentation.CasterBossBar;
import spellmob.util.Logs;

/** Coordinates the server-side attachment, its tick order and its NBT format. */
public final class SpellCaster implements ISpellCaster {

    public static final String CASTER_TAG = "spellmob_caster";

    private final Mob mob;
    private final MobCast casting;
    private final CasterVariants variants;
    private final PhaseShow phase = new PhaseShow();
    private final LearnedSpells learned;
    // Preserve vanilla goal identity and insertion order when restoring their priorities.
    private final List<RemovedAttackGoal> removedAttackGoals = new ArrayList<>();
    private @Nullable CasterBossBar bossBar;
    private @Nullable CastProgressBar castBar;
    private int escapeTicks;

    SpellCaster(Mob mob) {
        this.mob = mob;
        this.casting = new MobCast(mob, this::removeCastBar);
        this.variants = new CasterVariants(mob);
        this.learned = new LearnedSpells(mob);
    }

    @Override
    public void tick() {
        if (mob.isRemoved() || !(mob.level() instanceof ServerLevel level)) {
            removeCastBar();
            return;
        }
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        if (variants.renamed(mob)) {
            CastGoalSync.sync(mob);
            variants.recordIndex(variants.effectiveIndex(mob, rules));
        }
        if (variants.changed(mob, rules)) {
            phase.variantChanged();
        }
        if (variants.takePendingResync(casting.isCasting())) {
            CastGoalSync.sync(mob);
        }
        if (bossBar == null && SpellMobConfig.bossBarEnabled()) {
            bossBar = new CasterBossBar(mob);
        }
        if (bossBar != null) {
            bossBar.tick(variants.effectiveIndex(mob, rules));
        }
        if (!SpellMobConfig.enabled()) {
            cancel(CancelReason.DISABLED);
            phase.restore(mob);
            return;
        }
        casting.tickCooldowns();
        tickEscapeReset(level);
        if (phase.tick(level, mob, rules, phase.active() ? -1 : variants.effectiveIndex(mob, rules),
                casting, bossBar)) {
            CastGoalSync.sync(mob);
        }
        casting.tick();
        tickCastBar();
    }

    private void tickCastBar() {
        if (!SpellMobConfig.enabled() || !SpellMobConfig.castBarEnabled() || !mob.isAlive() || mob.isDeadOrDying()
                || !(mob.level() instanceof ServerLevel level)
                || castTicksRemaining() <= 0 || castDurationTicks() <= 0) {
            removeCastBar();
            return;
        }
        if (castBar == null) {
            AbstractSpell spell = castingSpell();
            if (spell != null) {
                boolean emptyTitle = this.bossBar != null && this.bossBar.visible();
                var definition = castingDefinition();
                int castLevel = definition == null ? 1 : definition.level();
                castBar = new CastProgressBar(mob, spell, castLevel, emptyTitle);
            }
        }
        if (castBar != null) {
            castBar.tick(level, castTicksRemaining(), castDurationTicks());
        }
    }

    private void tickEscapeReset(ServerLevel level) {
        if (!SpellMobConfig.bossResetOnEscape() || !SpellMobConfig.isBossCaster(mob)
                || level.getNearestPlayer(mob, SpellMobConfig.bossEscapeRadius()) != null) {
            escapeTicks = 0;
            return;
        }
        if (++escapeTicks < SpellMobConfig.bossEscapeGrace()) {
            return;
        }
        escapeTicks = 0;
        if (mob.getHealth() >= mob.getMaxHealth() && !variants.locked() && mob.getTarget() == null) {
            return;
        }
        mob.setHealth(mob.getMaxHealth());
        phase.reset(mob);
        if (bossBar != null) {
            bossBar.clearPhaseAppearance();
        }
        variants.clearLock();
        mob.setTarget(null);
        mob.getNavigation().stop();
        cancel(CancelReason.TARGET_LOST);
        CastGoalSync.sync(mob);
        Logs.debug("{} reset after the fight was abandoned", mob);
    }

    public void onJoinLevel() {
        phase.restoreOnJoin(mob);
    }

    public void onLeaveLevel() {
        cancel(CancelReason.UNLOADED);
        phase.restore(mob);
        removeBossBar();
    }

    public void onRulesReload(@Nullable SpellCasterRules rules) {
        if (!SpellMobConfig.enabled() || phase.invalidatedBy(rules)) {
            phase.restore(mob);
            if (bossBar != null) {
                bossBar.clearPhaseAppearance();
            }
        }
        if (rules == null && !mob.getTags().contains(CASTER_TAG)) {
            variants.clearLock();
            cancel(CancelReason.GOAL_STOPPED);
            removeBossBar();
        }
    }

    public int effectiveVariantIndex() {
        return effectiveVariantIndex(SpellCasterRegistry.get(mob.getType()));
    }

    public int effectiveVariantIndex(@Nullable SpellCasterRules rules) {
        return variants.effectiveIndex(mob, rules);
    }

    public void rememberRemovedAttackGoal(int priority, Goal goal) {
        if (removedAttackGoals.stream().noneMatch(removed -> removed.goal() == goal)) {
            removedAttackGoals.add(new RemovedAttackGoal(priority, goal));
        }
    }

    public void restoreAttackGoals() {
        if (removedAttackGoals.isEmpty()) {
            return;
        }
        Set<Goal> present = Collections.newSetFromMap(new IdentityHashMap<>());
        for (WrappedGoal wrapped : mob.goalSelector.getAvailableGoals()) {
            present.add(wrapped.getGoal());
        }
        for (RemovedAttackGoal removed : removedAttackGoals) {
            if (present.add(removed.goal())) {
                mob.goalSelector.addGoal(removed.priority(), removed.goal());
            }
        }
        removedAttackGoals.clear();
    }

    @Override
    public void removeBossBar() {
        removeCastBar();
        if (bossBar != null) {
            bossBar.remove();
            bossBar = null;
        }
    }

    public void removeCastBar() {
        if (castBar != null) {
            castBar.remove();
            castBar = null;
        }
    }

    public LearnedSpells learned() {
        return learned;
    }

    public boolean isPhaseActive() {
        return phase.active();
    }

    public int retryTicksRemaining() {
        return casting.retryTicksRemaining();
    }

    @Override
    public boolean isCasting() {
        return casting.isCasting();
    }

    @Override
    public boolean isCasting(SpellCastDefinition definition) {
        return casting.isCasting(definition);
    }

    @Override
    public @Nullable SpellCastDefinition castingDefinition() {
        return casting.castingDefinition();
    }

    @Override
    public int castTicksRemaining() {
        return casting.castTicksRemaining();
    }

    @Override
    public int castDurationTicks() {
        return casting.castDurationTicks();
    }

    @Override
    public @Nullable AbstractSpell castingSpell() {
        return casting.castingSpell();
    }

    @Override
    public boolean onGlobalCooldown() {
        return casting.onGlobalCooldown();
    }

    @Override
    public boolean isReady(SpellCastDefinition definition) {
        return !phase.active() && casting.isReady(definition);
    }

    @Override
    public boolean start(SpellCastDefinition definition, @Nullable LivingEntity target, @Nullable Vec3 position) {
        if (phase.active() || !casting.start(definition, target, position)) {
            return false;
        }
        tickCastBar();
        return true;
    }

    @Override
    public boolean startForced(SpellCastDefinition definition, @Nullable LivingEntity target, @Nullable Vec3 position) {
        return casting.startForced(definition, target, position);
    }

    @Override
    public void cancel(CancelReason reason) {
        casting.cancel(reason);
    }

    @Override
    public int cooldownTicks(SpellCastDefinition definition) {
        return casting.cooldownTicks(definition);
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        variants.save(tag);
        casting.save(tag);
        phase.save(tag);
        learned.save(tag);
        return tag;
    }

    void load(CompoundTag tag) {
        variants.load(tag);
        casting.load(tag);
        phase.load(tag);
        learned.load(tag);
    }

    private record RemovedAttackGoal(int priority, Goal goal) {
    }
}
