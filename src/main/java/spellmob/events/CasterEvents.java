package spellmob.events;

import java.util.List;
import java.util.function.Function;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.item.ItemTossEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import io.redspace.ironsspellbooks.api.events.SpellOnCastEvent;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.CastType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import spellmob.SpellMob;
import spellmob.capability.CancelReason;
import spellmob.capability.ISpellCaster;
import spellmob.capability.SpellCaster;
import spellmob.capability.SpellCasterAttachments;
import spellmob.config.SpellMobConfig;
import spellmob.data.DropEntry;
import spellmob.data.DropRule;
import spellmob.data.SpellCastDefinition;
import spellmob.data.SpellCasterData;
import spellmob.data.SpellCasterRegistry;
import spellmob.data.SpellCasterRules;
import spellmob.goal.CastGoalSync;
import spellmob.util.TargetResolver;
import spellmob.util.Summons;

/** All forge event hooks of the mod. */
@EventBusSubscriber(modid = SpellMob.MOD_ID)
public final class CasterEvents {

    private CasterEvents() {
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof Mob mob) {
            if (SpellCasterAttachments.peek(mob) instanceof SpellCaster caster) {
                caster.onJoinLevel();
            }
            // A mob that enters the level starts with vanilla goals only, so a type without rules
            // has none of ours to clean up: skip the goal list copy and the variant match entirely.
            // Learned pets have no rules either but still need their learned goals rebuilt.
            if (SpellCasterRegistry.get(mob.getType()) != null
                    || mob.getTags().contains(SpellCaster.CASTER_TAG)) {
                CastGoalSync.sync(mob);
            }
        }
    }

    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof Mob mob
                && SpellCasterAttachments.peek(mob) instanceof SpellCaster caster) {
            caster.onLeaveLevel();
        }
    }

    /**
     * Keeps the name of protected mobs: a name tag may only fill in a missing name, never replace
     * an existing one, unless the user is an operator and renaming is explicitly allowed.
     *
     * <p>This only stops manual name tag use. Commands and other mods that bypass player
     * interaction are out of scope, which is why protected mobs should also use tag based
     * selectors instead of name based ones.</p>
     */
    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof LivingEntity target)) {
            return;
        }
        if (!event.getItemStack().is(Items.NAME_TAG)) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!target.hasCustomName() || !SpellMobConfig.isNameProtected(target)) {
            return;
        }
        if (SpellMobConfig.allowOpsRename() && player.hasPermissions(2)) {
            return;
        }
        event.setCanceled(true);
        player.displayClientMessage(Component.translatableWithFallback(
                "spellmob.message.name_locked", "This creature's name is locked."), true);
    }

    @SubscribeEvent
    public static void onLivingTick(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Mob mob) || mob.level().isClientSide()) {
            return;
        }
        // Learned pets keep their caster ticking even when their type has no rules.
        if (SpellCasterRegistry.get(mob.getType()) == null
                && !mob.getTags().contains(SpellCaster.CASTER_TAG)) {
            return;
        }
        ISpellCaster caster = SpellCasterAttachments.peek(mob);
        if (caster != null) {
            caster.tick();
        }
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        // COMMON configs are loaded before the spell registry is guaranteed to be populated, so a
        // rule that references a spell may have been dropped on the first pass. Re-applying once the
        // server is up makes the config side authoritative without depending on load order.
        ConfigEvents.reapply();
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        CastGoalSync.tick(event.getServer());
        ScrollRituals.tick(event.getServer());
        GazeWatcher.tick(event.getServer());
        PetBehavior.tickAggressive(event.getServer(), event.getServer().overworld().getGameTime());
        PlayerCastingVisuals.tick(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        // Ritual bookkeeping lives in static maps; a stopped server must not leak the previous
        // world's entities into the next one (single player keeps the same JVM).
        ScrollRituals.clear(event.getServer());
    }

    @SubscribeEvent
    public static void onItemToss(ItemTossEvent event) {
        ScrollRituals.onItemToss(event);
    }

    @SubscribeEvent
    public static void onLivingHurt(LivingIncomingDamageEvent event) {
        LivingEntity hurt = event.getEntity();
        if (hurt.level().isClientSide()) {
            return;
        }
        Entity attacker = event.getSource().getEntity();
        if (!SpellMobConfig.summonFriendlyFire() && attacker != null
                && attacker.getUUID().equals(Summons.summoner(hurt))) {
            event.setCanceled(true);
            return;
        }
        if (event.getAmount() > 0.0F) {
            interruptIfConfigured(hurt);
        }
        trigger(hurt, SpellCasterData::onHurt, attacker instanceof LivingEntity living ? living : null);
        if (attacker instanceof Player player && hurt instanceof Mob mob) {
            engageAdaptive(mob, player);
        } else if (hurt instanceof ServerPlayer player && attacker instanceof Mob mob) {
            engageAdaptive(mob, player);
        }
        if (hurt instanceof ServerPlayer owner && attacker instanceof LivingEntity living) {
            PetBehavior.onOwnerHurt(owner, living);
        }
    }

    /**
     * Records the spells a player casts while fighting an adaptive boss.
     *
     * <p>The boss is found through the player's own combat state rather than through a tracking
     * area, so only bosses that actually fought the player end up remembering anything.</p>
     */
    @SubscribeEvent
    public static void onSpellCast(SpellOnCastEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        ResourceLocation spellId = ResourceLocation.tryParse(event.getSpellId());
        if (spellId == null) {
            return;
        }
        rememberSpell(player, spellId, player.getLastHurtMob());
        rememberSpell(player, spellId, player.getLastHurtByMob());
    }

    private static void rememberSpell(ServerPlayer player, ResourceLocation spellId, @Nullable Entity target) {
        if (!(target instanceof Mob mob)) {
            return;
        }
        SpellCaster caster = adaptiveCaster(mob);
        if (caster != null) {
            caster.learned().recordPlayerSpell(player, spellId);
        }
    }

    private static void engageAdaptive(Mob mob, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        SpellCaster caster = adaptiveCaster(mob);
        if (caster != null) {
            caster.learned().engage(serverPlayer);
        }
    }

    /**
     * @return the adaptive caster of a mob, or null when it cannot learn; avoids creating a
     *         caster for the thousands of mobs that are not tagged bosses
     */
    @Nullable
    private static SpellCaster adaptiveCaster(Mob mob) {
        if (!SpellMobConfig.adaptiveEnabled()) {
            return null;
        }
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        if (rules == null) {
            return null;
        }
        if (!mob.getTags().contains(SpellMobConfig.adaptiveTag())
                && !rules.adaptive(effectiveIndex(mob, rules))) {
            return null;
        }
        return SpellCasterAttachments.get(mob) instanceof SpellCaster spellCaster ? spellCaster : null;
    }

    /**
     * Breaks a cast whose spell is configured to lose concentration when its caster is hit.
     *
     * <p>Cancelling happens before the {@code onHurt} trigger runs, so a spell that reacts to
     * damage is free to start a new cast in the same tick; that is how "hit me and I teleport
     * away" setups are written.</p>
     */
    private static void interruptIfConfigured(LivingEntity hurt) {
        if (!(hurt instanceof Mob mob)) {
            return;
        }
        ISpellCaster caster = SpellCasterAttachments.peek(mob);
        if (caster == null) {
            return;
        }
        SpellCastDefinition casting = caster.castingDefinition();
        if (casting == null) {
            return;
        }
        AbstractSpell spell = casting.spell();
        if (spell != null && spell.getCastType() == CastType.CONTINUOUS) {
            // Channels follow the global switch plus the per mob immunity tag, so a boss can
            // keep channeling through damage while ordinary mobs are easy to interrupt.
            if (SpellMobConfig.interruptChannelsOnDamage() && !SpellMobConfig.isChannelImmune(mob)) {
                caster.cancel(CancelReason.DAMAGED);
            }
            return;
        }
        if (casting.interruptOnDamage()) {
            caster.cancel(CancelReason.DAMAGED);
        }
    }

    @SubscribeEvent
    public static void onLivingChangeTarget(LivingChangeTargetEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide() || event.getNewAboutToBeSetTarget() == null) {
            return;
        }
        if (event.getNewAboutToBeSetTarget().getUUID().equals(Summons.summoner(entity))) {
            event.setCanceled(true);
            return;
        }
        trigger(entity, SpellCasterData::onTarget, event.getNewAboutToBeSetTarget());
    }

    /**
     * Fires the two death based triggers: the dying mob's {@code onDeath} spell (forced and
     * instant, because it stops ticking) and the killer's {@code onKill} spell.
     */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide()) {
            return;
        }
        Entity attacker = event.getSource().getEntity();
        LivingEntity killer = attacker instanceof LivingEntity living && living != victim ? living : null;

        if (victim instanceof ServerPlayer player) {
            markNearbyDefeated(player);
        }

        if (victim instanceof Mob mob) {
            if (SpellCasterAttachments.peek(mob) instanceof SpellCaster caster) {
                caster.removeCastBar();
            }
            cast(mob, definition(mob, SpellCasterData::onDeath), killer, true);
        }
        if (killer instanceof Mob mob) {
            cast(mob, definition(mob, SpellCasterData::onKill), victim, false);
        }
    }

    /**
     * Remembers that an engaged boss beat the player, which unlocks learning their spells the
     * next time the two meet.
     */
    private static void markNearbyDefeated(ServerPlayer player) {
        if (!SpellMobConfig.adaptiveEnabled()) {
            return;
        }
        String tag = SpellMobConfig.adaptiveTag();
        List<Mob> nearby = player.level().getEntitiesOfClass(Mob.class,
                player.getBoundingBox().inflate(48.0D), mob -> true);
        for (Mob mob : nearby) {
            if (!mob.getTags().contains(tag)) {
                SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
                if (rules == null || !rules.adaptive(effectiveIndex(mob, rules))) {
                    continue;
                }
            }
            SpellCaster caster = adaptiveCaster(mob);
            if (caster != null) {
                caster.learned().markPlayerDefeated(player);
            }
        }
    }

    /**
     * Rolls the {@code dropRules} of a dying caster.
     *
     * <p>Every rule that matches the mob is rolled: the matched variant's own rules plus the
     * species wide ones. A definition that only carries {@code dropRules} still drops loot even
     * though it does not cast anything, which is useful for plain "loot variant" mobs.</p>
     */
    @SubscribeEvent
    public static void onLivingDrops(LivingDropsEvent event) {
        if (event.isCanceled()) {
            return;
        }
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide() || !(entity instanceof Mob mob)) {
            return;
        }
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        if (rules == null) {
            return;
        }
        List<DropRule> dropRules = rules.dropRulesFor(mob, effectiveIndex(mob, rules));
        if (dropRules.isEmpty()) {
            return;
        }
        Player killer = killerOf(event);
        int looting = lootingLevel(killer);
        for (DropRule rule : dropRules) {
            if (mob.getRandom().nextDouble() >= rule.chance()) {
                continue;
            }
            for (DropEntry drop : rule.drops()) {
                if (drop.requirePlayerKill() && killer == null) {
                    continue;
                }
                if (!drop.rolls(mob.getRandom())) {
                    continue;
                }
                for (ItemStack stack : drop.createStacks(mob, event.getSource(), killer, looting)) {
                    if (stack.isEmpty()) {
                        continue;
                    }
                    event.getDrops().add(scatteredDrop(mob, stack));
                }
            }
        }
    }


    /**
     * Looting level of the killing player, used for the bonus rolls of drop entries.
     *
     * <p>NeoForge no longer exposes the looting level on the drops event, so it is read from the
     * killer's enchantments directly. A missing enchantment registry entry is treated as level 0.</p>
     */
    private static int lootingLevel(@Nullable Player killer) {
        if (killer == null) {
            return 0;
        }
        try {
            return EnchantmentHelper.getEnchantmentLevel(
                    killer.level().registryAccess().holderOrThrow(Enchantments.LOOTING), killer);
        } catch (RuntimeException exception) {
            return 0;
        }
    }

    /**
     * Resolves the player responsible for a kill.
     *
     * <p>A tamed pet is an extension of its owner: without this, every drop entry that defaults to
     * {@code requirePlayerKill} silently skips when a wolf lands the last hit, which is exactly the
     * play style the pet support is meant to reward.</p>
     *
     * @param event the drops event
     * @return the player, or {@code null} when the kill was not player driven
     */
    private static @Nullable Player killerOf(LivingDropsEvent event) {
        if (event.getSource().getEntity() instanceof Player player) {
            return player;
        }
        if (event.getSource().getEntity() instanceof TamableAnimal pet
                && pet.getOwner() instanceof Player owner) {
            return owner;
        }
        return null;
    }

    private static void trigger(LivingEntity entity, Function<SpellCasterData, @Nullable SpellCastDefinition> selector,
                                @Nullable LivingEntity preferred) {
        if (entity instanceof Mob mob) {
            cast(mob, definition(mob, selector), preferred, false);
        }
    }

    /**
     * Creates a drop entity with the same slight scatter vanilla loot uses.
     */
    private static ItemEntity scatteredDrop(Mob mob, ItemStack stack) {
        double spread = 0.6D;
        double x = mob.getX() + (mob.getRandom().nextDouble() - 0.5D) * spread;
        double y = mob.getY() + 0.4D + mob.getRandom().nextDouble() * 0.4D;
        double z = mob.getZ() + (mob.getRandom().nextDouble() - 0.5D) * spread;
        ItemEntity drop = new ItemEntity(mob.level(), x, y, z, stack);
        drop.setDefaultPickUpDelay();
        return drop;
    }

    /**
     * Resolves the variant index an event trigger should read (lock first).
     */
    private static int effectiveIndex(Mob mob, SpellCasterRules rules) {
        ISpellCaster caster = SpellCasterAttachments.peek(mob);
        if (caster instanceof SpellCaster spellCaster) {
            return spellCaster.effectiveVariantIndex(rules);
        }
        return rules.effectiveIndex(mob, -1);
    }

    private static @Nullable SpellCastDefinition definition(
            Mob mob, Function<SpellCasterData, @Nullable SpellCastDefinition> selector) {
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        SpellCasterData data = rules == null ? null : rules.resolve(effectiveIndex(mob, rules));
        return data == null ? null : selector.apply(data);
    }

    private static void cast(Mob mob, @Nullable SpellCastDefinition definition,
                             @Nullable LivingEntity preferred, boolean forced) {
        if (definition == null) {
            return;
        }
        // Stale goals can outlive a datapack reload, so re-check that this type still has rules.
        if (SpellCasterRegistry.get(mob.getType()) == null) {
            return;
        }
        ISpellCaster existing = SpellCasterAttachments.peek(mob);
        // No attachment means no cooldown has ever been recorded, so the readiness check can be
        // skipped; start() validates the rest and the attachment is created only after the target
        // and the conditions have passed.
        if (!forced && existing != null && !existing.isReady(definition)) {
            return;
        }
        TargetResolver.Resolved resolved = TargetResolver.resolve(mob, definition, preferred);
        if (resolved == null) {
            return;
        }
        if (!definition.conditions().test(mob, resolved.entity())) {
            return;
        }
        ISpellCaster caster = SpellCasterAttachments.get(mob);
        if (caster == null) {
            return;
        }
        if (forced) {
            caster.startForced(definition, resolved.entity(), resolved.position());
        } else {
            caster.start(definition, resolved.entity(), resolved.position());
        }
    }
}
