package spellmob.boss;

import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import spellmob.capability.CancelReason;
import spellmob.casting.MobCast;
import spellmob.data.PhaseEffect;
import spellmob.data.SpellCastDefinition;
import spellmob.data.SpellCasterRules;
import spellmob.presentation.CasterBossBar;
import spellmob.presentation.CastingPresentation;
import spellmob.presentation.PhasePresentation;
import spellmob.util.Logs;

/** Runs the phase effects and restores the entity flags temporarily owned by the show. */
public final class PhaseShow {

    private final Set<Integer> played = new LinkedHashSet<>();
    private @Nullable Scene scene;
    private @Nullable EntityFlags savedFlags;
    private int shownVariant = -1;

    public boolean active() {
        return scene != null;
    }

    public void variantChanged() {
        shownVariant = -1;
    }

    /** Returns true when a show ended and the caster should rebuild its goals. */
    public boolean tick(ServerLevel level, Mob mob, @Nullable SpellCasterRules rules, int index,
                        MobCast casting, @Nullable CasterBossBar bar) {
        if (scene != null) {
            PhaseEffect effect = rules == null ? null : rules.phase(scene.index());
            if (effect == null) {
                restore(mob);
                return true;
            }
            int elapsed = mob.tickCount - scene.startTick();
            if (elapsed <= PhasePresentation.BURST_TICKS) {
                PhasePresentation.burst(level, mob, colour(rules, scene.index()), effect.burst(),
                        elapsed / (double) PhasePresentation.BURST_TICKS);
            }
            if (elapsed == 5 && effect.summon() != null) {
                PhasePresentation.summon(level, mob, effect.summon());
            }
            if (elapsed == 10) {
                PhasePresentation.knockback(level, mob, effect.knockback());
            }
            if (elapsed < effect.freezeTicks()) {
                mob.setDeltaMovement(0.0D, mob.getDeltaMovement().y, 0.0D);
            }
            if (elapsed >= effect.invulnerableTicks() && mob.isInvulnerable() != scene.flags().invulnerable()) {
                mob.setInvulnerable(scene.flags().invulnerable());
            }
            if (elapsed >= effect.phaseTicks()) {
                restore(mob);
                Logs.debug("{} finished its phase show", mob);
                return true;
            }
            return false;
        }

        PhaseEffect effect = rules == null ? null : rules.phase(index);
        if (effect == null || index == shownVariant || (!effect.replay() && played.contains(index))) {
            return false;
        }
        scene = new Scene(index, mob.tickCount, new EntityFlags(mob.isInvulnerable(), mob.isNoAi()));
        shownVariant = index;
        played.add(index);
        casting.cancel(CancelReason.PHASE_CHANGE);
        mob.getNavigation().stop();
        mob.setDeltaMovement(Vec3.ZERO);
        mob.setInvulnerable(true);
        mob.setNoAi(true);
        PhasePresentation.start(level, mob, effect, colour(rules, index));
        if (bar != null) {
            bar.setPhaseAppearance(effect.bossBarColor(), effect.bossBarName());
        }
        Logs.debug("{} entered phase {} for {} ticks", mob, index, effect.phaseTicks());
        return false;
    }

    public boolean invalidatedBy(@Nullable SpellCasterRules rules) {
        return scene != null && (rules == null || rules.phase(scene.index()) == null);
    }

    public void reset(Mob mob) {
        restore(mob);
        played.clear();
    }

    public void restore(Mob mob) {
        EntityFlags flags = scene == null ? savedFlags : scene.flags();
        if (flags != null) {
            mob.setInvulnerable(flags.invulnerable());
            mob.setNoAi(flags.noAi());
        }
        scene = null;
        savedFlags = null;
    }

    public void restoreOnJoin(Mob mob) {
        // Attachment load runs before vanilla reads NoAI. Apply the snapshot once loading finishes.
        if (savedFlags != null) {
            restore(mob);
        }
    }

    public void save(CompoundTag tag) {
        if (!played.isEmpty()) {
            ListTag list = new ListTag();
            for (int index : played) {
                list.add(IntTag.valueOf(index));
            }
            tag.put("playedPhases", list);
        }
        // Chunk serialization can happen before the leave event. Save the underlying flags.
        EntityFlags flags = scene == null ? savedFlags : scene.flags();
        if (flags != null) {
            CompoundTag stored = new CompoundTag();
            stored.putBoolean("invulnerable", flags.invulnerable());
            stored.putBoolean("noAi", flags.noAi());
            tag.put("phaseOriginalFlags", stored);
        }
    }

    public void load(CompoundTag tag) {
        ListTag list = tag.getList("playedPhases", Tag.TAG_INT);
        for (int i = 0; i < list.size(); i++) {
            played.add(list.getInt(i));
        }
        if (tag.get("phaseOriginalFlags") instanceof CompoundTag stored) {
            savedFlags = new EntityFlags(stored.getBoolean("invulnerable"), stored.getBoolean("noAi"));
        }
    }

    private static Vector3f colour(SpellCasterRules rules, int index) {
        for (SpellCastDefinition definition : rules.resolve(index).goals()) {
            AbstractSpell spell = SpellRegistry.getSpell(definition.spellId());
            if (spell != null && spell != SpellRegistry.none()) {
                return CastingPresentation.schoolColour(spell);
            }
        }
        return new Vector3f(1.0F, 0.78F, 0.35F);
    }

    private record Scene(int index, int startTick, EntityFlags flags) {
    }

    private record EntityFlags(boolean invulnerable, boolean noAi) {
    }
}
