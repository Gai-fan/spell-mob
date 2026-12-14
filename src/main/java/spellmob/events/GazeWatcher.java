package spellmob.events;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.jetbrains.annotations.Nullable;
import spellmob.SpellMob;
import spellmob.capability.SpellCaster;
import spellmob.capability.SpellCasterAttachments;
import spellmob.config.SpellMobConfig;
import spellmob.data.SpellCastDefinition;
import spellmob.network.SpellMobNetwork;
import spellmob.presentation.PetGazePanel;

/** Samples the owner's line of sight and owns the lifetime of their private panel. */
@EventBusSubscriber(modid = SpellMob.MOD_ID)
public final class GazeWatcher {
    private static final Map<UUID, Viewer> VIEWERS = new HashMap<>();

    private GazeWatcher() {
    }

    static void tick(MinecraftServer server) {
        int tick = server.getTickCount();
        boolean enabled = SpellMobConfig.gazeEnabled();
        double distance = SpellMobConfig.gazeDistance();
        boolean refresh = tick % SpellMobConfig.gazeIntervalTicks() == 0;
        int holdTicks = SpellMobConfig.gazeHoldTicks();
        int lingerTicks = SpellMobConfig.gazeLingerTicks();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Viewer viewer = VIEWERS.get(player.getUUID());
            if (viewer == null) {
                continue;
            }
            if (!enabled || distance <= 0.0D || !player.isAlive() || player.isSpectator()) {
                viewer.clear();
                continue;
            }
            viewer.tick(player, distance, tick, refresh, holdTicks, lingerTicks);
        }
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Viewer previous = VIEWERS.put(player.getUUID(), new Viewer(SpellMobNetwork.clientHasMod(player)));
            if (previous != null) {
                previous.clear();
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Viewer viewer = VIEWERS.remove(player.getUUID());
            if (viewer != null) {
                viewer.clear();
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        clearGaze(event);
    }

    @SubscribeEvent
    public static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        clearGaze(event);
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        VIEWERS.values().forEach(Viewer::clear);
        VIEWERS.clear();
    }

    private static void clearGaze(PlayerEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Viewer viewer = VIEWERS.get(player.getUUID());
            if (viewer != null) {
                viewer.clear();
            }
        }
    }

    private static boolean canView(ServerPlayer player, TamableAnimal pet) {
        return pet.isAlive() && !pet.isRemoved() && pet.level() == player.level()
                && pet.isTame() && player.getUUID().equals(pet.getOwnerUUID())
                && !pet.hasIndirectPassenger(player);
    }

    private static @Nullable TamableAnimal pickPet(ServerPlayer player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 end = player.pick(range, 1.0F, false).getLocation();
        AABB search = new AABB(eye, end).inflate(1.0D);
        double nearestDistance = eye.distanceToSqr(end);
        Entity nearest = null;
        for (Entity candidate : player.level().getEntities(player, search,
                entity -> entity.isPickable() && !entity.isSpectator())) {
            AABB box = candidate.getBoundingBox();
            Vec3 hit = box.contains(eye) ? eye : box.clip(eye, end).orElse(null);
            if (hit != null && eye.distanceToSqr(hit) < nearestDistance) {
                nearestDistance = eye.distanceToSqr(hit);
                nearest = candidate;
            }
        }
        return nearest instanceof TamableAnimal pet && canView(player, pet) ? pet : null;
    }

    private static final class Viewer {
        private final boolean hasIconFont;
        private @Nullable Integer targetId;
        private int targetSince;
        private @Nullable Integer lostSince;
        private @Nullable PetGazePanel panel;

        private Viewer(boolean hasIconFont) {
            this.hasIconFont = hasIconFont;
        }

        private void tick(ServerPlayer owner, double distance, int tick, boolean refresh,
                          int holdTicks, int lingerTicks) {
            TamableAnimal target = null;
            if (targetId != null) {
                if (owner.serverLevel().getEntity(targetId) instanceof TamableAnimal pet && canView(owner, pet)
                        && pet.getBoundingBox().distanceToSqr(owner.getEyePosition()) <= distance * distance) {
                    target = pet;
                } else {
                    clear();
                }
            }
            if (target == null && !refresh) {
                return;
            }

            TamableAnimal pet = pickPet(owner, distance);
            if (pet == null) {
                if (panel == null) {
                    clear();
                    return;
                }
                if (lostSince == null) {
                    lostSince = tick;
                    targetSince = 0;
                }
                if (tick - lostSince >= lingerTicks) {
                    clear();
                } else if (refresh && target != null) {
                    updatePanel(owner, target);
                    if (panel == null) {
                        clear();
                    }
                }
                return;
            }

            if (pet != target) {
                clear();
                targetId = pet.getId();
                targetSince = tick;
            } else if (lostSince != null) {
                lostSince = null;
                targetSince = tick;
            }
            if (panel == null && tick - targetSince >= holdTicks || panel != null && refresh) {
                updatePanel(owner, pet);
            }
        }

        private void updatePanel(ServerPlayer owner, TamableAnimal pet) {
            boolean detail = owner.isShiftKeyDown() || !SpellMobConfig.gazeRequireSneakForDetail();
            boolean showIcons = SpellMobConfig.gazeShowIcons();
            if (!detail && (!showIcons || !SpellMobConfig.gazeIconOnlyWhenStanding())) {
                hidePanel();
                return;
            }
            List<SpellCastDefinition> spells = SpellCasterAttachments.peek(pet) instanceof SpellCaster caster
                    ? caster.learned().learnedDefinitions() : List.of();
            if (spells.isEmpty()) {
                hidePanel();
                return;
            }
            if (panel == null) {
                panel = new PetGazePanel(owner);
            }
            panel.update(owner, pet, spells, detail, showIcons, hasIconFont);
        }

        private void hidePanel() {
            if (panel != null) {
                panel.remove();
                panel = null;
            }
        }

        private void clear() {
            hidePanel();
            targetId = null;
            targetSince = 0;
            lostSince = null;
        }
    }
}
