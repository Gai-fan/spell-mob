package spellmob.capability;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import spellmob.data.SpellCasterRules;

/** Tracks the sticky variant and the entity changes that require rebuilding its goals. */
final class CasterVariants {

    private @Nullable Component name;
    private float health;
    private boolean tamed;
    private boolean initialized;
    private boolean resyncPending;
    private int lastIndex = -1;
    private int locked = -1;

    CasterVariants(Mob mob) {
        name = mob.getCustomName();
    }

    boolean renamed(Mob mob) {
        Component current = mob.getCustomName();
        if (current == name) {
            return false;
        }
        name = current;
        locked = -1;
        return true;
    }

    void recordIndex(int index) {
        lastIndex = index;
    }

    boolean changed(Mob mob, @Nullable SpellCasterRules rules) {
        float currentHealth = mob.getHealth();
        boolean currentTamed = mob instanceof TamableAnimal pet && pet.isTame();
        if (!initialized) {
            initialized = true;
            health = currentHealth;
            tamed = currentTamed;
            lastIndex = effectiveIndex(mob, rules);
            return false;
        }
        if (currentHealth == health && currentTamed == tamed) {
            return false;
        }
        health = currentHealth;
        tamed = currentTamed;
        int index = effectiveIndex(mob, rules);
        if (index == lastIndex) {
            return false;
        }
        lastIndex = index;
        resyncPending = true;
        return true;
    }

    boolean takePendingResync(boolean casting) {
        if (!resyncPending || casting) {
            return false;
        }
        resyncPending = false;
        return true;
    }

    int effectiveIndex(Mob mob, @Nullable SpellCasterRules rules) {
        if (rules == null) {
            locked = -1;
            return -1;
        }
        if (locked >= 0 && !rules.isSticky(locked)) {
            locked = -1;
        }
        int matched = rules.variantIndex(mob);
        if (rules.isSticky(matched) && (locked < 0 || matched < locked)) {
            locked = matched;
        }
        return locked < 0 ? matched : matched < 0 ? locked : Math.min(matched, locked);
    }

    boolean locked() {
        return locked >= 0;
    }

    void clearLock() {
        locked = -1;
    }

    void save(CompoundTag tag) {
        if (locked()) {
            tag.putInt("lockedVariant", locked);
        }
    }

    void load(CompoundTag tag) {
        locked = tag.contains("lockedVariant") ? tag.getInt("lockedVariant") : -1;
    }
}
