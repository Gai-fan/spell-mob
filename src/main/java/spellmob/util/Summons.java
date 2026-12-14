package spellmob.util;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/** Stores the owner of a phase summon on the entity so the relationship survives saving. */
public final class Summons {

    public static final String KEY = "SpellMobSummoner";

    private Summons() {
    }

    public static void mark(Entity entity, UUID summoner) {
        entity.getPersistentData().putUUID(KEY, summoner);
    }

    public static @Nullable UUID summoner(Entity entity) {
        CompoundTag data = entity.getPersistentData();
        return data.hasUUID(KEY) ? data.getUUID(KEY) : null;
    }
}
