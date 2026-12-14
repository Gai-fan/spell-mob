package spellmob.casting;

import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.magic.SpellSelectionManager;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.CastSource;
import io.redspace.ironsspellbooks.api.spells.CastType;
import io.redspace.ironsspellbooks.capabilities.magic.SyncedSpellData;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import spellmob.capability.CancelReason;
import spellmob.config.SpellMobConfig;
import spellmob.data.SpellCastDefinition;
import spellmob.presentation.CastingPresentation;
import spellmob.util.Logs;

/** Runs one mob's Iron's Spellbooks cast callbacks and owns their cooldowns. */
public final class MobCast {

    private static final int FAILED_CAST_BACKOFF_TICKS = 20;
    private static final int CHANNEL_REPEAT_INTERVAL = 10;

    private final Mob mob;
    private final Runnable onCastEnd;
    private final ResourceLocation entityId;
    private final Map<String, Integer> cooldowns = new HashMap<>();
    private MagicData magicData;
    private ActiveCast active;
    private int globalCooldown;
    private int retryAtTick;
    // Completion callbacks can fire onHurt and try to start another cast before reset.
    private boolean resolving;

    public MobCast(Mob mob) {
        this(mob, () -> {});
    }

    public MobCast(Mob mob, Runnable onCastEnd) {
        this.mob = mob;
        this.onCastEnd = onCastEnd;
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        this.entityId = id == null ? ResourceLocation.withDefaultNamespace("unknown") : id;
    }

    public void tickCooldowns() {
        if (globalCooldown > 0) {
            globalCooldown--;
        }
        if (cooldowns.isEmpty()) {
            return;
        }
        var iterator = cooldowns.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue() <= 1) {
                iterator.remove();
            } else {
                entry.setValue(entry.getValue() - 1);
            }
        }
    }

    public void tick() {
        ActiveCast cast = this.active;
        if (cast == null) {
            return;
        }
        if (!mob.isAlive() || mob.isDeadOrDying()) {
            cancel(CancelReason.CASTER_DIED);
            return;
        }
        cast.ticks++;
        // Spells such as starfall schedule their effects against the ISS cast clock.
        magicData().handleCastDuration();
        // Re-aim before completion so projectiles track movement on the last tick.
        try {
            aimAt(cast);
        } catch (Throwable throwable) {
            Logs.error("Spell " + cast.spell.getSpellId() + " threw while aiming", throwable);
            cancel(CancelReason.INTERNAL_ERROR);
            return;
        }
        int remaining = cast.totalTicks - cast.ticks;
        if (remaining <= 0) {
            complete(cast);
            return;
        }
        if (shouldAbort(cast)) {
            cancel(CancelReason.TARGET_LOST);
            return;
        }
        CastingPresentation.onCastTick(mob, cast.spell, cast.ticks, cast.totalTicks);
        try {
            cast.spell.onServerCastTick(level(), cast.level, mob, magicData());
            repeatChannelOnCast(cast, remaining);
        } catch (Throwable throwable) {
            Logs.error("Spell " + cast.spell.getSpellId() + " threw while ticking its cast", throwable);
            cancel(CancelReason.INTERNAL_ERROR);
        }
    }

    private MagicData magicData() {
        if (magicData == null) {
            magicData = new MagicData(true);
            magicData.setSyncedData(new SyncedSpellData(mob));
        }
        return magicData;
    }

    private void aimAt(ActiveCast cast) {
        Vec3 aim = cast.position;
        if (aim == null) {
            LivingEntity target = cast.target;
            aim = target != null && target.isAlive() ? target.getEyePosition() : null;
        }
        if (aim == null) {
            return;
        }
        mob.getLookControl().setLookAt(aim.x, aim.y, aim.z, 30.0F, 30.0F);
        // Snap rotation now so rays have the intended direction before the look controller ticks.
        mob.lookAt(EntityAnchorArgument.Anchor.EYES, aim);
        mob.setYHeadRot(mob.getYRot());
        mob.yBodyRot = mob.getYRot();
    }

    private boolean shouldAbort(ActiveCast cast) {
        LivingEntity target = cast.target;
        if (target == null || target == mob) {
            return false;
        }
        if (!target.isAlive() || target.isRemoved()) {
            return true;
        }
        double limit = cast.definition.effectiveRange() + 4.0D;
        if (mob.distanceToSqr(target) > limit * limit) {
            return true;
        }
        if (cast.definition.target().lineOfSight() && !mob.getSensing().hasLineOfSight(target)) {
            return true;
        }
        try {
            return cast.spell.shouldAIStopCasting(cast.level, mob, target);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    public boolean isCasting() {
        return active != null;
    }

    public int retryTicksRemaining() {
        return Math.max(0, this.retryAtTick - this.mob.tickCount);
    }

    public boolean isCasting(SpellCastDefinition definition) {
        return active != null && active.definition.equals(definition);
    }

    public @Nullable SpellCastDefinition castingDefinition() {
        ActiveCast cast = this.active;
        return cast == null ? null : cast.definition;
    }

    public int castTicksRemaining() {
        ActiveCast cast = this.active;
        return cast == null ? 0 : Math.max(0, cast.totalTicks - cast.ticks);
    }

    public int castDurationTicks() {
        ActiveCast cast = this.active;
        return cast == null ? 0 : cast.totalTicks;
    }

    public @Nullable AbstractSpell castingSpell() {
        ActiveCast cast = this.active;
        return cast == null ? null : cast.spell;
    }

    public boolean onGlobalCooldown() {
        return this.globalCooldown > 0;
    }

    public boolean isReady(SpellCastDefinition definition) {
        if (resolving || active != null || !SpellMobConfig.enabled()
                || mob.tickCount < retryAtTick) {
            return false;
        }
        if (!mob.isAlive() || mob.isDeadOrDying()) {
            return false;
        }
        // A sitting pet stays put; casting would either yank it out of the sit or waste a spell.
        if (mob instanceof TamableAnimal tame && tame.isOrderedToSit()) {
            return false;
        }
        ServerLevel level = level();
        if (level == null) {
            return false;
        }
        if (isBlacklisted(level)) {
            return false;
        }
        if (cooldownTicks(definition) > 0) {
            return false;
        }
        AbstractSpell spell = definition.spell();
        return spell != null && spell.isEnabled();
    }

    public boolean start(SpellCastDefinition definition, @Nullable LivingEntity target, @Nullable Vec3 position) {
        return start(definition, target, position, false);
    }

    public boolean startForced(SpellCastDefinition definition, @Nullable LivingEntity target, @Nullable Vec3 position) {
        return start(definition, target, position, true);
    }

    private boolean start(SpellCastDefinition definition, @Nullable LivingEntity target, @Nullable Vec3 position,
                          boolean forced) {
        if (forced) {
            // Death triggers bypass readiness and close any cast already in flight.
            if (resolving || !SpellMobConfig.enabled()) {
                return false;
            }
            ServerLevel forcedLevel = level();
            if (forcedLevel == null || isBlacklisted(forcedLevel)) {
                return false;
            }
            if (active != null) {
                cancel(CancelReason.CASTER_DIED);
            }
        } else if (!isReady(definition)) {
            return false;
        }
        if (!forced && definition.chance() < 1.0D && mob.getRandom().nextDouble() >= definition.chance()) {
            return false;
        }
        ServerLevel level = level();
        AbstractSpell spell = definition.spell();
        if (level == null || spell == null) {
            return backOff();
        }
        if (level.getServer().getPlayerList().getPlayers().isEmpty()) {
            return backOff();
        }
        int castLevel = Math.max(1, Math.min(definition.level(), spell.getMaxLevel()));

        Vec3 aim = position != null ? position : target != null && target != mob ? target.getEyePosition() : null;
        if (aim != null) {
            mob.lookAt(EntityAnchorArgument.Anchor.EYES, aim);
            mob.getLookControl().setLookAt(aim.x, aim.y, aim.z, 30.0F, 30.0F);
        }

        try {
            if (!spell.checkPreCastConditions(level, castLevel, mob, magicData())) {
                Logs.debug("{} failed pre-cast conditions for {}", mob, definition.spellId());
                return backOff();
            }
        } catch (Throwable throwable) {
            Logs.error("Spell " + definition.spellId() + " threw in checkPreCastConditions", throwable);
            return backOff();
        }

        int castTime = forced ? 0
                : definition.castTimeTicks() >= 0 ? definition.castTimeTicks()
                : Math.max(0, spell.getEffectiveCastTime(castLevel, mob));
        int cooldownTicks = definition.cooldownTicks() >= 0 ? definition.cooldownTicks()
                : Math.max(1, spell.getSpellCooldown() * 20);
        if (!forced && !PetMana.canPay(mob, spell, castLevel)) {
            // A pet without enough of its owner's mana simply waits; it must not burn the cooldown.
            return backOff();
        }

        boolean channel = castTime > 0 && spell.getCastType() == CastType.CONTINUOUS;
        int scaledCooldown = (int) Math.max(1L, Math.round(cooldownTicks * SpellMobConfig.cooldownMultiplier()));
        String key = cooldownKey(definition);
        if (!channel) {
            cooldowns.put(key, scaledCooldown);
        }

        try {
            magicData().initiateCast(spell, castLevel, castTime, CastSource.MOB,
                    SpellSelectionManager.MAINHAND);
            spell.onServerPreCast(level, castLevel, mob, magicData());
            PetMana.spend(mob, spell, castLevel);
        } catch (Throwable throwable) {
            Logs.error("Spell " + definition.spellId() + " threw while starting its cast", throwable);
            if (this.magicData != null) {
                this.magicData.resetCastingState();
            }
            if (!channel) {
                cooldowns.remove(key);
            }
            return backOff();
        }

        this.retryAtTick = 0;
        ActiveCast cast = new ActiveCast(definition, spell, castLevel, castTime, target, position,
                channel, scaledCooldown, key);
        this.active = cast;
        this.globalCooldown = Math.max(this.globalCooldown, SpellMobConfig.globalCooldownTicks());
        Logs.debug("{} starts casting {} (level {}, {} ticks)", mob, definition.spellId(), castLevel, castTime);
        CastingPresentation.onCastStart(mob, spell, castTime);
        if (castTime <= 0) {
            complete(cast);
        }
        return true;
    }

    private void complete(ActiveCast cast) {
        this.active = null;
        this.resolving = true;
        onCastEnd.run();
        ServerLevel level = level();
        try {
            if (level != null && (!cast.channel || !cast.repeatedOnCast)) {
                // A channel already resolved its final tick through repeatChannelOnCast.
                cast.spell.onCast(level, cast.level, mob, CastSource.MOB, magicData());
            }
        } catch (Throwable throwable) {
            Logs.error("Spell " + cast.spell.getSpellId() + " threw in onCast", throwable);
        }
        try {
            if (level != null) {
                cast.spell.onServerCastComplete(level, cast.level, mob, magicData(), false);
            }
        } catch (Throwable throwable) {
            Logs.error("Spell " + cast.spell.getSpellId() + " threw in onServerCastComplete", throwable);
        } finally {
            magicData().resetCastingState();
            this.resolving = false;
        }
        if (cast.totalTicks > 0) {
            CastingPresentation.onCastFinish(mob, cast.spell, cast.totalTicks);
        }
        applyCooldown(cast);
    }

    // Match the ISS cadence for channeled spells.
    private void repeatChannelOnCast(ActiveCast cast, int remaining) {
        if (!cast.channel || !cast.definition.repeatOnCast()) {
            return;
        }
        if ((remaining + 1) % CHANNEL_REPEAT_INTERVAL != 0) {
            return;
        }
        cast.repeatedOnCast = true;
        cast.spell.onCast(level(), cast.level, mob, CastSource.MOB, magicData());
    }

    // Channeled casts start their cooldown at the end, even when interrupted.
    private void applyCooldown(ActiveCast cast) {
        if (cast.channel && cast.cooldownTicks > 0) {
            cooldowns.put(cast.cooldownKey, cast.cooldownTicks);
        }
    }

    public void cancel(CancelReason reason) {
        ActiveCast cast = this.active;
        if (cast == null) {
            return;
        }
        this.active = null;
        this.resolving = true;
        onCastEnd.run();
        ServerLevel level = level();
        if (level != null && cast.ticks > 0) {
            try {
                cast.spell.onServerCastComplete(level, cast.level, mob, magicData(), true);
            } catch (Throwable throwable) {
                Logs.error("Spell " + cast.spell.getSpellId() + " threw while being cancelled", throwable);
            }
        }
        if (this.magicData != null) {
            this.magicData.resetCastingState();
        }
        this.resolving = false;
        applyCooldown(cast);
        Logs.debug("{} stops casting {} ({})", mob, cast.spell.getSpellId(), reason.message());
        CastingPresentation.onCastCancelled(mob, reason);
    }

    public int cooldownTicks(SpellCastDefinition definition) {
        return Math.max(cooldowns.getOrDefault(cooldownKey(definition), 0), this.globalCooldown);
    }

    private static String cooldownKey(SpellCastDefinition definition) {
        String group = definition.cooldownGroup();
        return group == null ? definition.spellId().toString() : "group:" + group;
    }

    private @Nullable ServerLevel level() {
        return mob.level() instanceof ServerLevel serverLevel ? serverLevel : null;
    }

    private boolean isBlacklisted(ServerLevel level) {
        return SpellMobConfig.isEntityBlacklisted(entityId)
                || SpellMobConfig.isDimensionBlacklisted(level.dimension().location());
    }

    private boolean backOff() {
        retryAtTick = mob.tickCount + FAILED_CAST_BACKOFF_TICKS;
        return false;
    }

    public void save(CompoundTag tag) {
        if (!cooldowns.isEmpty()) {
            CompoundTag stored = new CompoundTag();
            cooldowns.forEach((key, ticks) -> stored.putInt(key, ticks));
            tag.put("cooldowns", stored);
        }
        if (this.globalCooldown > 0) {
            tag.putInt("globalCooldown", this.globalCooldown);
        }
    }

    public void load(CompoundTag tag) {
        globalCooldown = Math.max(0, tag.getInt("globalCooldown"));
        cooldowns.clear();
        CompoundTag stored = tag.getCompound("cooldowns");
        for (String key : stored.getAllKeys()) {
            int ticks = stored.getInt(key);
            if (!key.isEmpty() && ticks > 0) {
                cooldowns.put(key, ticks);
            }
        }
    }

    /** One in-flight cast. */
    private static final class ActiveCast {

        private final SpellCastDefinition definition;
        private final AbstractSpell spell;
        private final int level;
        private final int totalTicks;
        private final @Nullable LivingEntity target;
        private final @Nullable Vec3 position;
        private final boolean channel;
        private final int cooldownTicks;
        private final String cooldownKey;
        private int ticks;
        private boolean repeatedOnCast;

        private ActiveCast(SpellCastDefinition definition, AbstractSpell spell, int level, int totalTicks,
                           @Nullable LivingEntity target, @Nullable Vec3 position,
                           boolean channel, int cooldownTicks, String cooldownKey) {
            this.definition = definition;
            this.spell = spell;
            this.level = level;
            this.totalTicks = totalTicks;
            this.target = target;
            this.position = position;
            this.channel = channel;
            this.cooldownTicks = cooldownTicks;
            this.cooldownKey = cooldownKey;
        }
    }
}
