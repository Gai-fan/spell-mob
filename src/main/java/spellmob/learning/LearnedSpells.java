package spellmob.learning;

import io.redspace.ironsspellbooks.api.registry.SpellRegistry;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import spellmob.capability.SpellCaster;
import spellmob.config.SpellMobConfig;
import spellmob.data.CastConditions;
import spellmob.data.SpellCastDefinition;
import spellmob.data.SpellCasterRegistry;
import spellmob.data.SpellCasterRules;
import spellmob.data.TargetSpec;
import spellmob.goal.CastGoalSync;
import spellmob.util.Logs;

/** Stores the spellbook shared by scroll-learning pets and adaptive bosses. */
public final class LearnedSpells {

    private final Mob mob;
    private final Map<UUID, List<ResourceLocation>> encounterSpells = new HashMap<>();
    private final Set<UUID> engagedPlayers = new HashSet<>();
    private final Set<UUID> defeatedPlayers = new HashSet<>();
    private final Map<ResourceLocation, Integer> learnedSpells = new LinkedHashMap<>();
    private long scrollCooldownEnd;

    public LearnedSpells(Mob mob) {
        this.mob = mob;
    }

    private boolean isAdaptive() {
        if (!SpellMobConfig.adaptiveEnabled()) {
            return false;
        }
        SpellCasterRules rules = SpellCasterRegistry.get(mob.getType());
        if (rules == null) {
            return false;
        }
        return mob.getTags().contains(SpellMobConfig.adaptiveTag()) || rules.adaptive(mob);
    }

    /** Learns from a previously defeated player when a new fight begins. */
    public void engage(Player player) {
        if (!isAdaptive()) {
            return;
        }
        UUID id = player.getUUID();
        if (engagedPlayers.add(id) && defeatedPlayers.remove(id) && learnFrom(id)) {
            CastGoalSync.sync(mob);
        }
    }

    public void recordPlayerSpell(Player player, ResourceLocation spellId) {
        if (!isAdaptive()) {
            return;
        }
        UUID id = player.getUUID();
        if (!engagedPlayers.contains(id) && !defeatedPlayers.contains(id)) {
            return;
        }
        List<ResourceLocation> spells = encounterSpells.computeIfAbsent(id, key -> new ArrayList<>());
        if (spells.contains(spellId) || spells.size() >= SpellMobConfig.adaptiveRememberedSpells()) {
            return;
        }
        spells.add(spellId);
    }

    public void markPlayerDefeated(Player player) {
        UUID id = player.getUUID();
        if (engagedPlayers.remove(id)) {
            defeatedPlayers.add(id);
        }
    }

    public List<SpellCastDefinition> learnedDefinitions() {
        if (learnedSpells.isEmpty()) {
            return List.of();
        }
        boolean pet = isTamed();
        int priority = pet ? SpellMobConfig.petCastPriority(mob.getType()) : SpellMobConfig.learnedPriority();
        double range = pet ? SpellMobConfig.petCastRange() : 24.0D;
        List<SpellCastDefinition> definitions = new ArrayList<>(learnedSpells.size());
        int configuredCooldown = SpellMobConfig.learnedCooldownTicks();
        for (Map.Entry<ResourceLocation, Integer> entry : learnedSpells.entrySet()) {
            ResourceLocation spellId = entry.getKey();
            AbstractSpell spell = SpellRegistry.getSpell(spellId);
            if (spell == null || !spell.isEnabled()) {
                continue;
            }
            int cooldown = configuredCooldown >= 0 ? configuredCooldown
                    : SpellMobConfig.learnedSpellCooldown(spell.getSpellCooldown());
            definitions.add(new SpellCastDefinition(spellId, Math.max(1, entry.getValue()),
                    cooldown, priority, range,
                    TargetSpec.attackTarget(), -1, 10, CastConditions.NONE, false, null, 1.0D, true, null,
                    "learned/" + spellId));
        }
        return definitions;
    }

    public boolean usesSmartPetSelection() {
        return SpellMobConfig.petSmartSelection()
                && isTamed()
                && !this.learnedSpells.isEmpty();
    }

    /** Favors close-range or ranged spells based on the target, with a first-ready fallback. */
    public @Nullable SpellCastDefinition pickLearnedSpell(@Nullable LivingEntity target,
                                                              ToIntFunction<SpellCastDefinition> cooldownTicks) {
        List<SpellCastDefinition> definitions = learnedDefinitions();
        List<SpellCastDefinition> ready = new ArrayList<>(definitions.size());
        for (SpellCastDefinition definition : definitions) {
            if (cooldownTicks.applyAsInt(definition) <= 0) {
                ready.add(definition);
            }
        }
        if (ready.isEmpty()) {
            return null;
        }
        if (target == null) {
            return ready.get(0);
        }
        boolean airborne = !target.onGround() && target.getY() > this.mob.getY() + 1.25D;
        boolean close = this.mob.distanceTo(target) <= 4.0D;
        boolean preferred = preferredExists(ready, close);
        SpellCastDefinition best = null;
        for (SpellCastDefinition definition : ready) {
            String path = definition.spellId().getPath();
            boolean melee = isMeleeSpell(path);
            boolean grounded = isGroundSpell(path);
            if (airborne && grounded) {
                continue;
            }
            if (melee != close) {
                if (best != null && (close ? isMeleeSpell(best.spellId().getPath())
                        : !isMeleeSpell(best.spellId().getPath()))) {
                    continue;
                }
                if (best == null && preferred) {
                    continue;
                }
            }
            if (best == null || definition.level() > best.level()) {
                best = definition;
            }
        }
        return best != null ? best : ready.get(0);
    }

    private static boolean preferredExists(List<SpellCastDefinition> ready, boolean close) {
        for (SpellCastDefinition definition : ready) {
            if (isMeleeSpell(definition.spellId().getPath()) == close) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMeleeSpell(String path) {
        return path.contains("fang") || path.contains("claw") || path.contains("bite")
                || path.contains("strike") || path.contains("slash") || path.contains("punch")
                || path.contains("stomp") || path.contains("pounce") || path.contains("maul");
    }

    private static boolean isGroundSpell(String path) {
        return path.contains("stomp") || path.contains("fissure") || path.contains("earthquake")
                || path.contains("ground") || path.contains("magma") || path.contains("quagmire");
    }

    /** Returns true when the scroll adds a spell or upgrades its level. */
    public boolean learnScrollSpell(ResourceLocation spellId, int level) {
        int clamped = Math.clamp(level, 1, maxLevel(spellId));
        int current = learnedSpells.getOrDefault(spellId, 0);
        if (clamped <= current) {
            return false;
        }
        learnedSpells.put(spellId, clamped);
        mob.addTag(SpellCaster.CASTER_TAG);
        Logs.debug("{} learned {} level {} from a scroll", mob, spellId, clamped);
        return true;
    }

    public int learnedLevel(ResourceLocation spellId) {
        return learnedSpells.getOrDefault(spellId, 0);
    }

    public int learnedCount() {
        return learnedSpells.size();
    }

    public long scrollCooldownRemaining(long now) {
        return Math.max(0L, this.scrollCooldownEnd - now);
    }

    public void startScrollCooldown(long now, int ticks) {
        this.scrollCooldownEnd = now + Math.max(0, ticks);
    }

    /** Clears the scroll learning cooldown, used by {@code /spellmob resetcooldown}. */
    public void clearScrollCooldown() {
        this.scrollCooldownEnd = 0L;
    }

    private boolean learnFrom(UUID playerId) {
        if (learnedSpells.size() >= SpellMobConfig.maxLearnedSpells()) {
            return false;
        }
        List<ResourceLocation> cast = encounterSpells.get(playerId);
        if (cast == null) {
            return false;
        }
        List<ResourceLocation> candidates = new ArrayList<>();
        for (ResourceLocation spellId : cast) {
            if (learnedSpells.containsKey(spellId) || SpellMobConfig.isAdaptiveBlacklisted(spellId)) {
                continue;
            }
            AbstractSpell spell = SpellRegistry.getSpell(spellId);
            if (spell == null || !spell.isEnabled()) {
                continue;
            }
            candidates.add(spellId);
        }
        if (candidates.isEmpty()) {
            return false;
        }
        ResourceLocation picked = candidates.get(mob.getRandom().nextInt(candidates.size()));
        AbstractSpell pickedSpell = SpellRegistry.getSpell(picked);
        learnedSpells.put(picked, pickedSpell == null ? 1 : pickedSpell.getMaxLevel());
        Logs.debug("{} learned {} from {}", mob, picked, playerId);
        return true;
    }

    public void save(CompoundTag tag) {
        if (scrollCooldownEnd > 0L) {
            tag.putLong("scrollCooldownEnd", scrollCooldownEnd);
        }
        if (learnedSpells.isEmpty() && engagedPlayers.isEmpty() && defeatedPlayers.isEmpty()
                && encounterSpells.isEmpty()) {
            return;
        }
        CompoundTag state = new CompoundTag();
        state.put("learned", learnedTags());
        state.put("engaged", uuids(engagedPlayers));
        state.put("defeated", uuids(defeatedPlayers));
        CompoundTag encounters = new CompoundTag();
        encounterSpells.forEach((uuid, spells) -> encounters.put(uuid.toString(), strings(spells)));
        state.put("encounters", encounters);
        tag.put("adaptive", state);
    }

    public void load(CompoundTag tag) {
        scrollCooldownEnd = Math.max(0L, tag.getLong("scrollCooldownEnd"));
        learnedSpells.clear();
        engagedPlayers.clear();
        defeatedPlayers.clear();
        encounterSpells.clear();
        if (!tag.contains("adaptive")) {
            return;
        }
        CompoundTag state = tag.getCompound("adaptive");
        if (state.get("learned") instanceof ListTag list) {
            readLearned(list);
        }
        engagedPlayers.addAll(uuids(state.getList("engaged", Tag.TAG_STRING)));
        defeatedPlayers.addAll(uuids(state.getList("defeated", Tag.TAG_STRING)));
        CompoundTag encounters = state.getCompound("encounters");
        for (String key : encounters.getAllKeys()) {
            try {
                encounterSpells.put(UUID.fromString(key), ids(encounters.getList(key, Tag.TAG_STRING)));
            } catch (IllegalArgumentException ignored) {
                // A corrupt key is simply dropped; it cannot match a player anyway.
            }
        }
    }

    private static ListTag strings(List<ResourceLocation> ids) {
        ListTag list = new ListTag();
        for (ResourceLocation id : ids) {
            list.add(StringTag.valueOf(id.toString()));
        }
        return list;
    }

    private ListTag learnedTags() {
        ListTag list = new ListTag();
        learnedSpells.forEach((id, level) -> {
            CompoundTag entry = new CompoundTag();
            entry.putString("id", id.toString());
            entry.putInt("level", level);
            list.add(entry);
        });
        return list;
    }


    private void readLearned(ListTag list) {
        boolean hasLevels = list.getElementType() == Tag.TAG_COMPOUND;
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = hasLevels ? list.getCompound(i) : null;
            ResourceLocation id = ResourceLocation.tryParse(hasLevels ? entry.getString("id") : list.getString(i));
            if (id != null) {
                int max = maxLevel(id);
                learnedSpells.put(id, hasLevels ? Math.clamp(entry.getInt("level"), 1, max) : max);
            }
        }
    }

    private static int maxLevel(ResourceLocation id) {
        AbstractSpell spell = SpellRegistry.getSpell(id);
        return spell == null ? 1 : Math.max(1, spell.getMaxLevel());
    }

    private boolean isTamed() {
        return mob instanceof TamableAnimal pet && pet.isTame();
    }

    private static ListTag uuids(Set<UUID> ids) {
        ListTag list = new ListTag();
        for (UUID id : ids) {
            list.add(StringTag.valueOf(id.toString()));
        }
        return list;
    }

    private static List<ResourceLocation> ids(ListTag list) {
        List<ResourceLocation> ids = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            ResourceLocation id = ResourceLocation.tryParse(list.getString(i));
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static Set<UUID> uuids(ListTag list) {
        Set<UUID> ids = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            try {
                ids.add(UUID.fromString(list.getString(i)));
            } catch (IllegalArgumentException ignored) {
                // Skip malformed entries rather than failing the whole tag.
            }
        }
        return ids;
    }
}
