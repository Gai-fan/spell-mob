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
import net.minecraftforge.event.AttachCapabilitiesEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import io.redspace.ironsspellbooks.api.events.SpellOnCastEvent;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.CastType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.jetbrains.annotations.Nullable;
import spellmob.SpellMob;
import spellmob.capability.CancelReason;
import spellmob.capability.ISpellCaster;
import spellmob.capability.SpellCaster;
import spellmob.capability.SpellCasterCapability;
import spellmob.config.SpellMobConfig;
import spellmob.data.DropEntry;
import spellmob.data.DropRule;
import spellmob.data.SpellCastDefinition;
import spellmob.data.SpellCasterData;
import spellmob.data.SpellCasterRegistry;
import spellmob.data.SpellCasterRules;
import spellmob.goal.CastGoalSync;
import spellmob.util.TargetResolver;

/** All forge event hooks of the mod. */
@Mod.EventBusSubscriber(modid = SpellMob.MOD_ID)
public final class CasterEvents {

    private CasterEvents() {
    }

    @SubscribeEvent
    public static void onAttachCapabilities(AttachCapabilitiesEvent<Entity> event) {
        SpellCasterCapability.onAttachCapabilities(event);
    }

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (event.getEntity() instanceof Mob mob) {
            // A mob that enters the level starts with vanilla goals only, so a type without rules
            // has none of ours to clean up: skip the goal list copy and the variant match entirely.
            // Pets that learned a scroll have no rules either, but their learned goals must be
            // restored as well, hence the tag check.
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
        if (event.getEntity() instanceof Mob mob) {
            // Same gate as the tick handler: a mob that never had a caster must not allocate one
            // just because its chunk unloaded. Casts of mobs whose rules were removed by a reload
            // are cancelled by CastGoalSync#sync instead.
            if (SpellCasterRegistry.get(mob.getType()) == null
                    && !mob.getTags().contains(SpellCaster.CASTER_TAG)) {
                return;
            }
            mob.getCapability(SpellCasterCapability.capability())
                    .ifPresent(caster -> {
                        caster.cancel(CancelReason.UNLOADED);
                        // The bar is a player facing object: leaving it behind keeps a ghost bar on
                        // the screen of everyone who was standing next to the mob.
                        caster.removeBossBar();
                    });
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
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        if (!(event.getEntity() instanceof Mob mob) || mob.level().isClientSide()) {
            return;
        }
        // Types without rules can never cast, so skip the capability lookup for them. This keeps
        // the per tick cost proportional to the configured mobs instead of every mob in the world.
        // Mobs that learned a scroll keep their caster alive even without rules.
        if (SpellCasterRegistry.get(mob.getType()) == null
                && !mob.getTags().contains(SpellCaster.CASTER_TAG)) {
            return;
        }
        mob.getCapability(SpellCasterCapability.capability()).ifPresent(ISpellCaster::tick);
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        // COMMON configs are loaded before the spell registry is guaranteed to be populated, so a
        // rule that references a spell may have been dropped on the first pass. Re-applying once the
        // server is up makes the config side authoritative without depending on load order.
        ConfigEvents.reapply();
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            CastGoalSync.tick(event.getServer());
            ScrollRituals.tick(event.getServer());
            PetBehavior.tickAggressive(event.getServer(),
                    event.getServer().overworld().getGameTime());
            PlayerCastingVisuals.tick(event.getServer());
        }
    }

    @SubscribeEvent
    public static void onServerStopped(net.minecraftforge.event.server.ServerStoppedEvent event) {
        // The ritual bookkeeping lives in static maps; a stopped server must not leak the previous
        // worlds' entities into the next one (single player keeps the same JVM).
        ScrollRituals.clear(event.getServer());
    }

    @SubscribeEvent
    public static void onLivingHurt(LivingHurtEvent event) {
        LivingEntity hurt = event.getEntity();
        if (hurt.level().isClientSide()) {
            return;
        }
        if (event.getAmount() > 0.0F) {
            interruptIfConfigured(hurt);
        }
        Entity attacker = event.getSource().getEntity();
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

    @SubscribeEvent
    public static void onItemToss(ItemTossEvent event) {
        ScrollRituals.onItemToss(event);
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
            caster.recordPlayerSpell(player, spellId);
        }
    }

    private static void engageAdaptive(Mob mob, Player player) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }
        SpellCaster caster = adaptiveCaster(mob);
        if (caster != null) {
            caster.engage(serverPlayer);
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
        ISpellCaster caster = mob.getCapability(SpellCasterCapability.capability()).resolve().orElse(null);
        return caster instanceof SpellCaster spellCaster ? spellCaster : null;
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
        // Same reason as onEntityLeaveLevel, and this path is hit far more often: every hurt
        // animal would otherwise get a caster just to discover that it is not casting.
        if (SpellCasterRegistry.get(mob.getType()) == null) {
            return;
        }
        mob.getCapability(SpellCasterCapability.capability()).ifPresent(caster -> {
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
        });
    }

    @SubscribeEvent
    public static void onLivingChangeTarget(LivingChangeTargetEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide() || event.getNewTarget() == null) {
            return;
        }
        trigger(entity, SpellCasterData::onTarget, event.getNewTarget());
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
                caster.markPlayerDefeated(player);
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
                for (ItemStack stack : drop.createStacks(mob, killer, event.getLootingLevel())) {
                    if (stack.isEmpty()) {
                        continue;
                    }
                    event.getDrops().add(scatteredDrop(mob, stack));
                }
            }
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
     *
     * <p>Every entry used to spawn at the exact same point, so a boss dropping four stacks produced
     * one visually merged pile that could shove itself apart on the next tick.</p>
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
     * Resolves the variant index an event trigger should read.
     *
     * <p>Triggers used to read the raw selector match, so a sticky boss that healed above its phase
     * threshold fired the first phase's spells even though its goals were still locked into the
     * second phase. Reading the lock first keeps every path on the same variant.</p>
     */
    private static int effectiveIndex(Mob mob, SpellCasterRules rules) {
        ISpellCaster caster = mob.getCapability(SpellCasterCapability.capability()).resolve().orElse(null);
        if (caster instanceof SpellCaster spellCaster) {
            return spellCaster.effectiveVariantIndex();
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
        mob.getCapability(SpellCasterCapability.capability()).ifPresent(caster -> {
            if (!forced && !caster.isReady(definition)) {
                return;
            }
            TargetResolver.Resolved resolved = TargetResolver.resolve(mob, definition, preferred);
            if (resolved == null) {
                return;
            }
            if (!definition.conditions().test(mob, resolved.entity())) {
                return;
            }
            if (forced) {
                caster.startForced(definition, resolved.entity(), resolved.position());
            } else {
                caster.start(definition, resolved.entity(), resolved.position());
            }
        });
    }
}
