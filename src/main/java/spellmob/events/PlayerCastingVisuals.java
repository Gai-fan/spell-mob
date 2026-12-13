package spellmob.events;

import io.redspace.ironsspellbooks.api.magic.MagicData;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import spellmob.config.SpellMobConfig;
import spellmob.presentation.CastingPresentation;

/**
 * Draws the same casting circle mobs get under players, and optionally a small
 * level label above their head.
 *
 * <p>Enabled through {@code presentation.playerCircle} ({@code off}, {@code all}
 * or {@code tag}) so servers that dislike the extra particles can keep it off.
 * The label uses a server-side {@link Display.TextDisplay}, no client mod needed.</p>
 */
public final class PlayerCastingVisuals {

    private static final int EMIT_INTERVAL = 2;
    private static final String[] ROMAN = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    private static final Map<UUID, State> STATES = new HashMap<>();

    private PlayerCastingVisuals() {
    }

    public static void tick(MinecraftServer server) {
        if (server == null) {
            return;
        }
        if (!SpellMobConfig.enabled()) {
            clearAll();
            return;
        }
        boolean circles = !"off".equals(SpellMobConfig.playerCircleMode());
        boolean levels = !"off".equals(SpellMobConfig.playerLevelStyle());
        if (!circles && !levels) {
            clearAll();
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (ServerPlayer player : level.players()) {
                tickPlayer(level, player, circles, levels);
            }
        }
        STATES.entrySet().removeIf(entry -> {
            if (server.getPlayerList().getPlayer(entry.getKey()) != null) {
                return false;
            }
            discard(entry.getValue());
            return true;
        });
    }

    private static void tickPlayer(ServerLevel level, ServerPlayer player, boolean circles, boolean levels) {
        UUID id = player.getUUID();
        State state = STATES.get(id);

        AbstractSpell spell = null;
        int spellLevel = 0;
        MagicData magicData = MagicData.getPlayerMagicData(player);
        if (magicData != null && magicData.isCasting() && magicData.getCastingSpell() != null) {
            spell = magicData.getCastingSpell().getSpell();
            spellLevel = magicData.getCastingSpellLevel();
        }

        boolean allowed = spell != null && allowedFor(player);
        if (allowed) {
            if (state == null) {
                state = new State();
                STATES.put(id, state);
            }
            Vector3f colour = CastingPresentation.schoolColour(spell);
            state.colour = colour;
            state.casting = true;
            state.lastCastTick = player.tickCount;

            if (circles && player.tickCount % EMIT_INTERVAL == 0) {
                CastingPresentation.emitRingAt(level, player.position(),
                        SpellMobConfig.playerCircleRadius(), colour,
                        SpellMobConfig.playerCirclePoints());
            }
            if (levels) {
                state.label = ensureLabel(level, player, state.label, spellLevel, colour);
            }
            return;
        }

        if (state == null) {
            return;
        }
        if (state.casting) {
            state.casting = false;
            state.holdUntil = player.tickCount + SpellMobConfig.playerLevelMinTicks();
            CastingPresentation.emitBurstAt(level, player.position(), state.colour, 1.2D);
        }
        if (state.label != null) {
            if (!player.isAlive() || player.tickCount >= state.holdUntil) {
                state.label.discard();
                state.label = null;
            }
        }
    }

    private static boolean allowedFor(ServerPlayer player) {
        String mode = SpellMobConfig.playerCircleMode();
        if ("all".equals(mode)) {
            return true;
        }
        return "tag".equals(mode) && player.getTags().contains(SpellMobConfig.playerCircleTag());
    }

    private static @Nullable Display.TextDisplay ensureLabel(ServerLevel level, ServerPlayer player,
                                                             @Nullable Display.TextDisplay current,
                                                             int spellLevel, Vector3f colour) {
        String text = levelText(spellLevel);
        if (text == null) {
            if (current != null) {
                current.discard();
            }
            return null;
        }
        Vec3 position = new Vec3(player.getX(), player.getY() + player.getBbHeight() + 0.55D, player.getZ());
        Component component = Component.literal(text).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(rgb(colour))));
        if (current != null && current.level() == level && current.isAlive()) {
            current.load(textTag(component, level.registryAccess()));
            current.setPos(position.x, position.y, position.z);
            return current;
        }
        if (current != null) {
            current.discard();
        }
        Display.TextDisplay display = EntityType.TEXT_DISPLAY.create(level);
        if (display == null) {
            return null;
        }
        display.load(displayTag(component, level.registryAccess()));
        display.moveTo(position.x, position.y, position.z, 0.0F, 0.0F);
        display.setNoGravity(true);
        display.setInvulnerable(true);
        level.addFreshEntity(display);
        return display;
    }

    private static CompoundTag textTag(Component component, HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString("text", Component.Serializer.toJson(component, registries));
        return tag;
    }

    private static CompoundTag displayTag(Component component, HolderLookup.Provider registries) {
        CompoundTag tag = textTag(component, registries);
        tag.putInt("background", 0);
        tag.putByte("shadow", (byte) 1);
        tag.putString("billboard", "center");
        CompoundTag transformation = new CompoundTag();
        transformation.put("translation", floats(0.0F, 0.0F, 0.0F));
        transformation.put("left_rotation", floats(0.0F, 0.0F, 0.0F, 1.0F));
        transformation.put("scale", floats(0.6F, 0.6F, 0.6F));
        transformation.put("right_rotation", floats(0.0F, 0.0F, 0.0F, 1.0F));
        tag.put("transformation", transformation);
        return tag;
    }

    private static ListTag floats(float... values) {
        ListTag list = new ListTag();
        for (float value : values) {
            list.add(FloatTag.valueOf(value));
        }
        return list;
    }

    private static @Nullable String levelText(int spellLevel) {
        if (spellLevel <= 0) {
            return null;
        }
        return switch (SpellMobConfig.playerLevelStyle()) {
            case "off" -> null;
            case "arabic" -> Integer.toString(spellLevel);
            default -> roman(spellLevel);
        };
    }

    private static String roman(int value) {
        if (value <= 0) {
            return "?";
        }
        return value <= ROMAN.length ? ROMAN[value - 1] : Integer.toString(value);
    }

    private static int rgb(Vector3f colour) {
        int red = Math.max(0, Math.min(255, Math.round(colour.x() * 255.0F)));
        int green = Math.max(0, Math.min(255, Math.round(colour.y() * 255.0F)));
        int blue = Math.max(0, Math.min(255, Math.round(colour.z() * 255.0F)));
        return (red << 16) | (green << 8) | blue;
    }

    private static void discard(State state) {
        if (state.label != null) {
            state.label.discard();
            state.label = null;
        }
    }

    private static void clearAll() {
        for (State state : STATES.values()) {
            discard(state);
        }
        STATES.clear();
    }

    private static final class State {
        @Nullable
        private Display.TextDisplay label;
        private boolean casting;
        private int lastCastTick;
        private int holdUntil;
        private Vector3f colour = new Vector3f(1.0F, 1.0F, 1.0F);
    }
}
