package spellmob.events;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import org.jetbrains.annotations.Nullable;
import spellmob.SpellMob;
import spellmob.capability.SpellCaster;
import spellmob.capability.SpellCasterCapability;
import spellmob.config.SpellMobConfig;
import spellmob.data.SpellCastDefinition;
import spellmob.data.SpellCasterData;
import spellmob.data.SpellCasterRegistry;
import spellmob.data.SpellCasterRules;
import spellmob.data.SpellCasterVariant;
import spellmob.goal.CastGoalSync;
import spellmob.util.Logs;
import spellmob.util.TargetResolver;

/**
 * Operator commands used to inspect and refresh the loaded definitions.
 *
 * <p>Renaming a mob or adding a scoreboard tag changes which variant matches, but the goal set is
 * only rebuilt when something asks for it. Renames are picked up automatically by
 * {@code SpellCaster#tick()}; tags and {@code /reload} driven edits can be applied with
 * {@code /spellmob resync}.</p>
 */
@Mod.EventBusSubscriber(modid = SpellMob.MOD_ID)
public final class SpellMobCommands {

    /**
     * Spell id fragments that usually belong to projectile spells. A {@code POSITION} target on one
     * of those only turns the caster, so {@code validate} points it out.
     */
    private static final Pattern PROJECTILE_SPELL = Pattern.compile(
            "missile|bolt|ball|arrow|icicle|lance|ray|skull|boom|blast|spear|shard|orb|beam|shot|dart|spike");

    private SpellMobCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("spellmob")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("resync")
                        .executes(SpellMobCommands::resyncSelf)
                        .then(Commands.argument("targets", EntityArgument.entities())
                                .executes(context -> resync(context.getSource(),
                                        EntityArgument.getEntities(context, "targets")))))
                .then(Commands.literal("info")
                        .then(Commands.argument("target", EntityArgument.entity())
                                .executes(context -> info(context.getSource(),
                                        EntityArgument.getEntity(context, "target")))))
                .then(Commands.literal("why")
                        .then(Commands.argument("target", EntityArgument.entity())
                                .executes(context -> why(context.getSource(),
                                        EntityArgument.getEntity(context, "target")))))
                .then(Commands.literal("list")
                        .executes(context -> list(context.getSource())))
                .then(Commands.literal("dump")
                        .then(Commands.literal("spells")
                                .executes(context -> dumpSpells(context.getSource()))))
                .then(Commands.literal("validate")
                        .executes(context -> validate(context.getSource())))
                .then(Commands.literal("resetcooldown")
                        .executes(SpellMobCommands::resetCooldownSelf)
                        .then(Commands.argument("targets", EntityArgument.entities())
                                .executes(context -> resetCooldown(context.getSource(),
                                        EntityArgument.getEntities(context, "targets"))))));
    }

    private static int resyncSelf(CommandContext<CommandSourceStack> context) {
        Entity entity = context.getSource().getEntity();
        if (!(entity instanceof Mob mob)) {
            context.getSource().sendFailure(Component.literal("Run this as a mob, or pass <targets>"));
            return 0;
        }
        return resync(context.getSource(), List.of(mob));
    }

    private static int resetCooldownSelf(CommandContext<CommandSourceStack> context) {
        Entity entity = context.getSource().getEntity();
        if (!(entity instanceof Mob mob)) {
            context.getSource().sendFailure(Component.literal("Run this as a pet, or pass <targets>"));
            return 0;
        }
        return resetCooldown(context.getSource(), List.of(mob));
    }

    private static int resetCooldown(CommandSourceStack source, Collection<? extends Entity> targets) {
        int count = 0;
        for (Entity entity : targets) {
            if (!(entity instanceof Mob mob)) {
                continue;
            }
            SpellCaster caster = mob.getCapability(SpellCasterCapability.capability()).resolve()
                    .filter(SpellCaster.class::isInstance).map(SpellCaster.class::cast).orElse(null);
            if (caster == null) {
                continue;
            }
            caster.clearScrollCooldown();
            count++;
        }
        int reset = count;
        source.sendSuccess(() -> Component.literal("Reset the scroll learning cooldown of "
                + reset + " pet(s)"), true);
        return count;
    }

    private static int resync(CommandSourceStack source, Collection<? extends Entity> targets) {
        int count = 0;
        for (Entity entity : targets) {
            if (entity instanceof Mob mob) {
                CastGoalSync.sync(mob);
                count++;
            }
        }
        int resynced = count;
        source.sendSuccess(() -> Component.literal("Resynced " + resynced + " spell caster(s)"), true);
        return count;
    }

    private static int info(CommandSourceStack source, Entity entity) {
        if (!(entity instanceof Mob mob)) {
            source.sendFailure(Component.literal("Only mobs can be spell casters"));
            return 0;
        }
        String name = mob.getName().getString();
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        if (rules == null) {
            source.sendSuccess(() -> Component.literal(name + " has no spell_casters data"), false);
            return 1;
        }
        // Sticky phases live on the caster, so read the lock before falling back to the raw match.
        int index = mob.getCapability(SpellCasterCapability.capability())
                .resolve()
                .filter(caster -> caster instanceof SpellCaster)
                .map(caster -> ((SpellCaster) caster).effectiveVariantIndex())
                .orElseGet(() -> rules.effectiveIndex(mob, -1));
        SpellCasterData data = rules.resolve(index);
        source.sendSuccess(() -> Component.literal(name + " -> " + rules.describeMatch(index)
                + " [" + rules.source() + "]"), false);
        source.sendSuccess(() -> Component.literal("  goals=" + data.goals().size()
                + ", onHurt=" + (data.onHurt() != null)
                + ", onTarget=" + (data.onTarget() != null)
                + ", onDeath=" + (data.onDeath() != null)
                + ", onKill=" + (data.onKill() != null)), false);
        if (rules.disableAttackGoals(index)) {
            source.sendSuccess(() -> Component.literal("  vanilla melee/ranged attack goals removed")
                    .withStyle(ChatFormatting.GRAY), false);
        }
        if (data.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  this mob casts nothing")
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }
        for (SpellCastDefinition definition : data.goals()) {
            int remaining = mob.getCapability(SpellCasterCapability.capability())
                    .map(caster -> caster.cooldownTicks(definition))
                    .orElse(0);
            source.sendSuccess(() -> Component.literal("  - " + definition.spellId()
                    + " lv" + definition.level()
                    + " cd=" + remaining + "t"
                    + " prio=" + definition.priority()
                    + " range=" + String.format(Locale.ROOT, "%.1f", definition.effectiveRange())
                    + (definition.cooldownGroup() == null ? "" : " group=" + definition.cooldownGroup())
                    + (definition.chance() < 1.0D
                            ? " chance=" + String.format(Locale.ROOT, "%.2f", definition.chance()) : "")
                    + (definition.interruptOnDamage() ? " interruptOnDamage" : "")), false);
        }
        mob.getCapability(SpellCasterCapability.capability()).ifPresent(caster -> {
            SpellCastDefinition casting = caster.castingDefinition();
            if (casting != null) {
                source.sendSuccess(() -> Component.literal("  casting " + casting.spellId()
                        + " lv" + casting.level() + " (" + caster.castTicksRemaining() + "t left)")
                        .withStyle(ChatFormatting.AQUA), false);
            }
        });
        return 1;
    }

    /**
     * Explains why a mob is not casting right now.
     *
     * <p>{@code info} prints the rules, this command prints the verdict: it walks the same gates as
     * {@code SpellCaster#isReady} and then every configured spell, so a pack author can see whether
     * the block is a cooldown, a filter, a condition, a missing target or a phase lock.</p>
     *
     * @param source the command source
     * @param entity the mob to inspect
     * @return 1 when the mob was inspected
     */
    private static int why(CommandSourceStack source, Entity entity) {
        if (!(entity instanceof Mob mob)) {
            source.sendFailure(Component.literal("Only mobs can be spell casters"));
            return 0;
        }
        String name = mob.getName().getString();
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        SpellCaster caster = mob.getCapability(SpellCasterCapability.capability()).resolve()
                .filter(SpellCaster.class::isInstance).map(SpellCaster.class::cast).orElse(null);
        if (rules == null && caster == null) {
            source.sendSuccess(() -> Component.literal(name + " has no spell_casters data and no caster state"),
                    false);
            return 1;
        }
        int index = caster != null ? caster.effectiveVariantIndex()
                : rules.effectiveIndex(mob, -1);
        String match = rules == null ? "learned only" : rules.describeMatch(index);
        String origin = rules == null ? "?" : rules.source();
        source.sendSuccess(() -> Component.literal(name + " -> " + match + " [" + origin + "]"), false);
        source.sendSuccess(() -> Component.literal("  alive=" + mob.isAlive()
                + ", target=" + describeTarget(mob)
                + ", casting=" + (caster != null && caster.isCasting())), false);

        // Gates shared by every spell, reported once instead of on each line.
        if (!SpellMobConfig.enabled()) {
            source.sendSuccess(() -> Component.literal("  casting is disabled in the config")
                    .withStyle(ChatFormatting.RED), false);
        }
        if (caster == null) {
            source.sendSuccess(() -> Component.literal("  no caster state yet: nothing has ticked this mob, run /spellmob resync")
                    .withStyle(ChatFormatting.YELLOW), false);
        } else {
            if (caster.isPhaseActive()) {
                source.sendSuccess(() -> Component.literal("  a phase show owns this mob right now")
                        .withStyle(ChatFormatting.YELLOW), false);
            }
            if (caster.isCasting()) {
                SpellCastDefinition casting = caster.castingDefinition();
                if (casting != null) {
                    source.sendSuccess(() -> Component.literal("  casting " + casting.spellId()
                            + " lv" + casting.level() + " (" + caster.castTicksRemaining() + "t left)")
                            .withStyle(ChatFormatting.AQUA), false);
                }
            }
            int retry = caster.retryTicksRemaining();
            if (retry > 0) {
                source.sendSuccess(() -> Component.literal("  back-off after a failed attempt: " + retry + "t")
                        .withStyle(ChatFormatting.YELLOW), false);
            }
        }

        List<SpellCastDefinition> definitions = new ArrayList<>();
        if (rules != null) {
            definitions.addAll(rules.resolve(index).goals());
        }
        if (caster != null) {
            definitions.addAll(caster.learnedDefinitions());
        }
        if (definitions.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  no spells configured for this variant")
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }
        for (SpellCastDefinition definition : definitions) {
            String status = whyStatus(mob, caster, definition);
            ChatFormatting colour = status.equals("ready") ? ChatFormatting.GREEN
                    : status.equals("casting now") ? ChatFormatting.AQUA : ChatFormatting.GRAY;
            source.sendSuccess(() -> Component.literal("  - " + definition.spellId()
                    + " lv" + definition.level()
                    + " prio=" + definition.priority()
                    + (definition.hasWeight() ? " weight=" + definition.drawWeight() : "")
                    + " -> " + status).withStyle(colour), false);
        }
        return 1;
    }

    private static String describeTarget(Mob mob) {
        Entity target = mob.getTarget();
        return target == null ? "none" : target.getName().getString() + " (" + target.getId() + ")";
    }

    private static String whyStatus(Mob mob, @Nullable SpellCaster caster, SpellCastDefinition definition) {
        if (!SpellMobConfig.enabled()) {
            return "casting disabled in config";
        }
        if (caster == null) {
            return "no caster state";
        }
        if (caster.isCasting(definition)) {
            return "casting now";
        }
        if (caster.isCasting()) {
            return "another cast in progress";
        }
        if (caster.isPhaseActive()) {
            return "phase show in progress";
        }
        int retry = caster.retryTicksRemaining();
        if (retry > 0) {
            return "back-off " + retry + "t";
        }
        if (definition.hasWeight() && definition.drawWeight() <= 0) {
            return "weight 0 (fallback only)";
        }
        if (!mob.isAlive() || mob.isDeadOrDying()) {
            return "not alive";
        }
        if (mob instanceof TamableAnimal tame && tame.isOrderedToSit()) {
            return "sitting";
        }
        ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        if (SpellMobConfig.isEntityBlacklisted(typeId)
                || SpellMobConfig.isDimensionBlacklisted(mob.level().dimension().location())) {
            return "blacklisted by the config";
        }
        int cooldown = caster.cooldownTicks(definition);
        if (cooldown > 0) {
            return "cooldown " + cooldown + "t";
        }
        AbstractSpell spell = definition.spell();
        if (spell == null) {
            return "unknown spell id";
        }
        if (!spell.isEnabled()) {
            return "spell disabled in the Iron's Spellbooks config";
        }
        TargetResolver.Resolved resolved = TargetResolver.resolve(mob, definition, null);
        if (resolved == null) {
            return "no target (" + definition.target().type() + ")";
        }
        String conditions = definition.conditions().explain(mob, resolved.entity());
        if (conditions != null) {
            return conditions;
        }
        if (definition.chance() < 1.0D) {
            return "ready (chance " + Math.round(definition.chance() * 100.0D) + "%)";
        }
        return "ready";
    }

    private static int list(CommandSourceStack source) {
        List<ResourceLocation> ids = SpellCasterRegistry.ids();
        if (ids.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No spell_casters definitions loaded"), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal("Loaded " + ids.size() + " spell caster definition(s):"), false);
        for (ResourceLocation id : ids) {
            SpellCasterRules rules = SpellCasterRegistry.get(id);
            int variants = rules == null ? 0 : rules.variants().size();
            String origin = rules == null ? "?" : rules.source();
            source.sendSuccess(() -> Component.literal("  " + id + " (" + variants + " variant(s), " + origin + ")"),
                    false);
        }
        return ids.size();
    }

    /**
     * Writes every spell id the loaded Iron's Spellbooks registers to {@code config/spellmob-spells.txt}.
     *
     * <p>Spell ids are usually guessed from a wiki page, and a typo only shows up as a debug line at
     * load time. Dumping the registry turns that guesswork into a file the pack author can search.</p>
     */
    private static int dumpSpells(CommandSourceStack source) {
        List<AbstractSpell> spells = new ArrayList<>(SpellRegistry.REGISTRY.get().getValues());
        spells.sort(Comparator.comparing(AbstractSpell::getSpellId));
        StringBuilder text = new StringBuilder(8192);
        text.append("# SpellMob spell dump: ").append(spells.size())
                .append(" spell(s) registered by Iron's Spellbooks").append(System.lineSeparator());
        text.append("# id").append('\t').append("castType").append('\t').append("school")
                .append('\t').append("enabled").append(System.lineSeparator());
        for (AbstractSpell spell : spells) {
            String school;
            try {
                school = spell.getSchoolType() == null ? "?" : spell.getSchoolType().getId().toString();
            } catch (Throwable throwable) {
                // NoneSpell and a few utility spells have no school at all.
                school = "?";
            }
            text.append(spell.getSpellId()).append('\t')
                    .append(spell.getCastType()).append('\t')
                    .append(school).append('\t')
                    .append(spell.isEnabled()).append(System.lineSeparator());
        }
        Path file = FMLPaths.CONFIGDIR.get().resolve("spellmob-spells.txt");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
        } catch (IOException exception) {
            Logs.error("Could not write the spell dump to " + file, exception);
            source.sendFailure(Component.literal("Could not write " + file + ": " + exception.getMessage()));
            return 0;
        }
        int count = spells.size();
        source.sendSuccess(() -> Component.literal("Wrote " + count + " spell id(s) to " + file), true);
        return count;
    }

    /**
     * Re-checks every loaded cast definition against the current Iron's Spellbooks spell registry.
     *
     * <p>Useful after updating the spell mod or toggling spells in its config: entries that were
     * valid when the data pack loaded can become unusable later.</p>
     */
    private static int validate(CommandSourceStack source) {
        List<SpellCastDefinition> definitions = new ArrayList<>();
        for (ResourceLocation id : SpellCasterRegistry.ids()) {
            SpellCasterRules rules = SpellCasterRegistry.get(id);
            if (rules == null) {
                continue;
            }
            collect(rules.fallback(), definitions);
            for (SpellCasterVariant variant : rules.variants()) {
                collect(variant.data(), definitions);
            }
        }

        int problems = 0;
        for (SpellCastDefinition definition : definitions) {
            AbstractSpell spell = definition.spell();
            boolean usable = spell != null
                    && definition.spellId().toString().equals(spell.getSpellId())
                    && spell.isEnabled();
            if (!usable) {
                problems++;
                String message = definition.where() + ": " + definition.spellId()
                        + " is missing or disabled in the Iron's Spellbooks config";
                source.sendSuccess(() -> Component.literal("  " + message).withStyle(ChatFormatting.RED), false);
            }
        }
        int warnings = 0;
        for (SpellCastDefinition definition : definitions) {
            if (!definition.target().isPosition() || !definition.target().lineOfSight()) {
                continue;
            }
            if (!PROJECTILE_SPELL.matcher(definition.spellId().getPath()).find()) {
                continue;
            }
            warnings++;
            String message = definition.where() + ": " + definition.spellId()
                    + " is a projectile; a POSITION target only changes the direction it is fired in";
            source.sendSuccess(() -> Component.literal("  " + message).withStyle(ChatFormatting.YELLOW), false);
        }
        for (ResourceLocation id : SpellCasterRegistry.shadowed()) {
            source.sendSuccess(() -> Component.literal("  " + id
                    + ": config rule ignored, a data pack defines it").withStyle(ChatFormatting.YELLOW), false);
        }

        int checked = definitions.size();
        if (problems == 0 && warnings == 0) {
            source.sendSuccess(() -> Component.literal("All " + checked + " cast definition(s) are valid")
                    .withStyle(ChatFormatting.GREEN), false);
        } else if (problems == 0) {
            int found = warnings;
            source.sendSuccess(() -> Component.literal("All " + checked + " cast definition(s) are valid, "
                    + found + " warning(s)").withStyle(ChatFormatting.YELLOW), false);
        } else {
            int broken = problems;
            int hinted = warnings;
            source.sendSuccess(() -> Component.literal(broken + " problem(s) and " + hinted + " warning(s) in "
                    + checked + " cast definition(s)").withStyle(ChatFormatting.RED), false);
        }
        return problems + warnings;
    }

    private static void collect(SpellCasterData data, List<SpellCastDefinition> output) {
        output.addAll(data.goals());
        if (data.onHurt() != null) {
            output.add(data.onHurt());
        }
        if (data.onTarget() != null) {
            output.add(data.onTarget());
        }
        if (data.onDeath() != null) {
            output.add(data.onDeath());
        }
        if (data.onKill() != null) {
            output.add(data.onKill());
        }
    }
}
