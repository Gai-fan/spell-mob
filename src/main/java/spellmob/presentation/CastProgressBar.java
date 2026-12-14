package spellmob.presentation;

import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.BossEvent.BossBarColor;
import net.minecraft.world.entity.Mob;
import org.joml.Vector3f;
import spellmob.config.SpellMobConfig;

/** The server-side progress display for one timed mob cast. */
public final class CastProgressBar {

    private final Mob mob;
    private final ServerBossEvent bar;
    private int ticks;

    public CastProgressBar(Mob mob, AbstractSpell spell, int level, boolean emptyTitle) {
        this.mob = mob;
        Component title = emptyTitle ? Component.empty() : Component.translatableWithFallback(
                "spellmob.cast_bar.casting_level", "Casting %s Lv.%s", spell.getDisplayName(null), level);
        BossBarColor configured = SpellMobConfig.castBarColor();
        bar = new ServerBossEvent(title, configured == null ? schoolColour(spell) : configured,
                BossEvent.BossBarOverlay.NOTCHED_10);
    }

    public void tick(ServerLevel level, int remaining, int duration) {
        if (ticks % 2 == 0) {
            float progress = duration > 0 ? 1.0F - (float) remaining / duration : 0.0F;
            bar.setProgress(Mth.clamp(progress, 0.0F, 1.0F));
        }
        if (ticks % 20 == 0) {
            refreshPlayers(level);
        }
        ticks++;
    }

    public void remove() {
        bar.removeAllPlayers();
    }

    private void refreshPlayers(ServerLevel level) {
        double range = SpellMobConfig.castBarRange();
        double rangeSquared = range * range;
        for (ServerPlayer player : List.copyOf(bar.getPlayers())) {
            if (!canSee(player, level, rangeSquared)) {
                bar.removePlayer(player);
            }
        }
        for (ServerPlayer player : level.players()) {
            if (canSee(player, level, rangeSquared)) {
                bar.addPlayer(player);
            }
        }
    }

    private boolean canSee(ServerPlayer player, ServerLevel level, double rangeSquared) {
        return player.level() == level && !player.isRemoved() && !player.isSpectator()
                && player.distanceToSqr(mob) <= rangeSquared;
    }

    private static BossBarColor schoolColour(AbstractSpell spell) {
        Vector3f colour = CastingPresentation.schoolColour(spell);
        if (colour.lengthSquared() == 0.0F) {
            return BossBarColor.PURPLE;
        }
        BossBarColor closest = BossBarColor.PURPLE;
        float bestDistance = Float.POSITIVE_INFINITY;
        for (BossBarColor candidate : BossBarColor.values()) {
            int rgb = progressSpriteColour(candidate);
            float distance = colour.distanceSquared(
                    (rgb >> 16 & 0xFF) / 255.0F, (rgb >> 8 & 0xFF) / 255.0F, (rgb & 0xFF) / 255.0F);
            if (distance < bestDistance) {
                bestDistance = distance;
                closest = candidate;
            }
        }
        return closest;
    }

    /** The highlight row of each vanilla progress sprite represents its displayed colour. */
    private static int progressSpriteColour(BossBarColor colour) {
        return switch (colour) {
            case PINK -> 0xEC00B8;
            case BLUE -> 0x00B7EC;
            case RED -> 0xEC3500;
            case GREEN -> 0x1DEC00;
            case YELLOW -> 0xE9EC00;
            case PURPLE -> 0x7B00EC;
            case WHITE -> 0xECECEC;
        };
    }
}
