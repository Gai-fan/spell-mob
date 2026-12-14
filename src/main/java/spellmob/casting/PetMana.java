package spellmob.casting;

import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import spellmob.config.SpellMobConfig;

/** Applies the configured share of a pet cast's mana cost to its available owner. */
public final class PetMana {

    private PetMana() {
    }

    static boolean canPay(Mob mob, AbstractSpell spell, int level) {
        LivingEntity owner = owner(mob);
        return owner == null || MagicData.getPlayerMagicData(owner).getMana() >= cost(spell, level);
    }

    static void spend(Mob mob, AbstractSpell spell, int level) {
        LivingEntity owner = owner(mob);
        if (owner == null) {
            return;
        }
        float cost = cost(spell, level);
        if (cost > 0.0F) {
            MagicData data = MagicData.getPlayerMagicData(owner);
            data.setMana(Math.max(0.0F, data.getMana() - cost));
        }
    }

    private static @Nullable LivingEntity owner(Mob mob) {
        return SpellMobConfig.shareOwnerMana() && mob instanceof TamableAnimal pet && pet.isTame()
                ? pet.getOwner() : null;
    }

    public static float cost(AbstractSpell spell, int level) {
        return (float) Math.max(0.0D,
                spell.getManaCost(level) * SpellMobConfig.petManaCostMultiplier());
    }
}
