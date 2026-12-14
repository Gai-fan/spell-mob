package spellmob.presentation;

import com.google.gson.JsonObject;
import com.mojang.math.Transformation;
import io.redspace.ironsspellbooks.api.spells.AbstractSpell;
import io.redspace.ironsspellbooks.api.spells.SchoolType;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import spellmob.SpellMob;
import spellmob.casting.PetMana;
import spellmob.config.SpellMobConfig;
import spellmob.data.SpellCastDefinition;

/** Renders one pet's spellbook through a TextDisplay visible only on the owner's connection. */
public final class PetGazePanel {
    private static final ResourceLocation ICON_FONT = ResourceLocation.fromNamespaceAndPath(SpellMob.MOD_ID, "pet_spells");
    private static final int ICONS_PER_ROW = 8;
    private static final int DETAIL_LINE_WIDTH = 400;
    private static final float DETAIL_SCALE = 0.5F;
    private static final float ICON_SCALE = 0.8F;

    private final Connection connection;
    private final Display.TextDisplay display;
    private @Nullable View shown;

    public PetGazePanel(ServerPlayer owner) {
        connection = owner.connection.getConnection();
        display = new Display.TextDisplay(EntityType.TEXT_DISPLAY, owner.serverLevel());
    }

    public void update(ServerPlayer owner, TamableAnimal pet, List<SpellCastDefinition> definitions,
                       boolean detail, boolean showIcons, boolean hasIconFont) {
        List<Row> rows = definitions.stream().map(definition -> {
            AbstractSpell spell = definition.spell();
            int cooldown = detail ? fixedCooldownTicks(definition, spell) : 0;
            double manaCost = PetMana.cost(spell, definition.level());
            return new Row(spell, definition.level(), cooldown, manaCost);
        }).toList();
        View next = new View(rows, detail, showIcons, detail && "zh_cn".equalsIgnoreCase(owner.getLanguage()));
        Vec3 position = pet.position().add(0.0D, pet.getBbHeight() + 0.35D, 0.0D);
        boolean moved = !position.equals(display.position());
        boolean spawn = shown == null;
        if (!next.equals(shown)) {
            display.load(panelTag(text(owner, next, hasIconFont), detail, owner.registryAccess()));
            // Loading a partial entity tag resets position, so restore it before sending any packets.
            display.setPos(position);
            if (spawn) {
                connection.send(new ClientboundAddEntityPacket(display.getId(), display.getUUID(),
                        position.x, position.y, position.z, display.getXRot(), display.getYRot(),
                        display.getType(), 0, display.getDeltaMovement(), display.getYHeadRot()));
            }
            var values = display.getEntityData().packDirty();
            if (values != null) {
                connection.send(new ClientboundSetEntityDataPacket(display.getId(), values));
            }
            shown = next;
        }
        if (!spawn && moved) {
            display.setPos(position);
            connection.send(new ClientboundTeleportEntityPacket(display));
        }
    }

    public void remove() {
        if (shown != null && connection.isConnected()) {
            connection.send(new ClientboundRemoveEntitiesPacket(display.getId()));
        }
        shown = null;
    }

    private static int fixedCooldownTicks(SpellCastDefinition definition, AbstractSpell spell) {
        // ISS returns ticks. Match the reference panel's scaling and bounds.
        int ticks = definition.cooldownTicks() >= 0 ? definition.cooldownTicks() : spell.getSpellCooldown();
        long scaled = Math.round(ticks * SpellMobConfig.cooldownMultiplier());
        return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, scaled));
    }

    private static CompoundTag panelTag(Component text, boolean detail, HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putString(Display.TextDisplay.TAG_TEXT, Component.Serializer.toJson(text, registries));
        tag.putString(Display.TAG_BILLBOARD, "center");
        tag.putString("alignment", detail ? "left" : "center");
        tag.putInt("line_width", DETAIL_LINE_WIDTH);
        tag.putInt("background", detail ? 0xB0000000 : 0);
        tag.putBoolean("default_background", false);
        tag.putBoolean("see_through", false);
        float scale = detail ? DETAIL_SCALE : ICON_SCALE;
        Transformation transformation = new Transformation(null, null, new Vector3f(scale), null);
        tag.put(Display.TAG_TRANSFORMATION,
                Transformation.EXTENDED_CODEC.encodeStart(NbtOps.INSTANCE, transformation).result().orElseThrow());
        return tag;
    }

    private static Component text(ServerPlayer owner, View view, boolean hasIconFont) {
        MutableComponent text = Component.empty();
        for (int i = 0; i < view.rows().size(); i++) {
            if (i > 0) {
                text.append(Component.literal(view.detail() || i % ICONS_PER_ROW == 0 ? "\n" : " "));
            }
            Row row = view.rows().get(i);
            TextColor colour = schoolColour(row.spell());
            Component icon = view.showIcons() ? icon(row.spell(), hasIconFont, colour) : Component.empty();
            if (!view.detail()) {
                text.append(icon);
                continue;
            }
            SchoolType school = CastingPresentation.schoolOf(row.spell());
            Component schoolName = school == null ? label(view, "unknown_school")
                    : school.getDisplayName().copy().withStyle(style -> style.withColor(colour));
            Component mana = label(view, "mana_value", oneDecimal(row.manaCost()));
            MutableComponent detail = label(view, "row", label(view, "school", schoolName),
                    row.spell().getDisplayName(owner).withStyle(style -> style.withColor(colour)),
                    label(view, "level", row.level()),
                    label(view, "cooldown", oneDecimal(row.cooldownTicks() / 20.0D)), label(view, "mana", mana));
            text.append((view.showIcons() ? Component.empty().append(icon).append(Component.literal(" ")).append(detail)
                    : detail).withStyle(style -> style.withColor(colour)));
        }
        return text;
    }

    private static Component icon(AbstractSpell spell, boolean hasIconFont, TextColor colour) {
        String glyph = hasIconFont ? Assets.GLYPHS.get(spell.getSpellId()) : null;
        return glyph == null ? Component.literal("●").withStyle(style -> style.withColor(colour))
                : Component.literal(glyph).withStyle(style -> style.withFont(ICON_FONT));
    }

    private static TextColor schoolColour(AbstractSpell spell) {
        Vector3f rgb = CastingPresentation.schoolColour(spell);
        return TextColor.fromRgb(channel(rgb.x()) << 16 | channel(rgb.y()) << 8 | channel(rgb.z()));
    }

    private static int channel(float value) {
        return Math.round(Mth.clamp(value, 0.0F, 1.0F) * 255.0F);
    }

    private static String oneDecimal(double value) {
        String formatted = String.format(Locale.ROOT, "%.1f", value);
        return formatted.endsWith(".0") ? formatted.substring(0, formatted.length() - 2) : formatted;
    }

    private static MutableComponent label(View view, String label, Object... args) {
        String key = "spellmob.gaze." + label;
        JsonObject lang = view.chinese() ? Assets.CHINESE : Assets.ENGLISH;
        return Component.translatableWithFallback(key, GsonHelper.getAsString(lang, key), args);
    }

    private record Row(AbstractSpell spell, int level, int cooldownTicks, double manaCost) {
    }

    private record View(List<Row> rows, boolean detail, boolean showIcons, boolean chinese) {
    }

    private static final class Assets {
        private static final JsonObject ENGLISH = read("lang/en_us.json");
        private static final JsonObject CHINESE = read("lang/zh_cn.json");
        private static final Map<String, String> GLYPHS = loadGlyphs();

        private static Map<String, String> loadGlyphs() {
            Map<String, String> glyphs = new HashMap<>();
            read("pet_spell_glyphs.json").entrySet()
                    .forEach(entry -> glyphs.put(entry.getKey(), entry.getValue().getAsString()));
            return Map.copyOf(glyphs);
        }

        private static JsonObject read(String path) {
            try (InputStream stream = PetGazePanel.class.getResourceAsStream("/assets/spellmob/" + path)) {
                if (stream == null) {
                    throw new IllegalStateException("Missing SpellMob resource " + path);
                }
                return GsonHelper.parse(new InputStreamReader(stream, StandardCharsets.UTF_8));
            } catch (IOException exception) {
                throw new IllegalStateException("Unable to read SpellMob resource " + path, exception);
            }
        }
    }
}
