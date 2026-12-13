package spellmob.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraftforge.common.ForgeConfigSpec;
import org.jetbrains.annotations.Nullable;
import spellmob.util.Logs;

/**
 * Server side configuration.
 *
 * <p>Every accessor is safe to call before the config has been loaded: it then falls back to the
 * built-in default instead of throwing, so that mod construction and the first data pack reload
 * cannot blow up.</p>
 */
public final class SpellMobConfig {

    private static final ForgeConfigSpec.BooleanValue ENABLED;
    private static final ForgeConfigSpec.BooleanValue DEBUG_LOGGING;
    private static final ForgeConfigSpec.DoubleValue COOLDOWN_MULTIPLIER;
    private static final ForgeConfigSpec.DoubleValue MAX_RANGE;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> ENTITY_BLACKLIST;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> DIMENSION_BLACKLIST;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> PROTECTED_TAGS;
    private static final ForgeConfigSpec.BooleanValue ALLOW_OPS_RENAME;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> EXTRA_RULES;
    private static final ForgeConfigSpec.BooleanValue PRESENTATION_ENABLED;
    private static final ForgeConfigSpec.IntValue PRESENTATION_POINTS;
    private static final ForgeConfigSpec.IntValue BOSS_POINTS;
    private static final ForgeConfigSpec.DoubleValue RING_SCALE;
    private static final ForgeConfigSpec.DoubleValue PRESENTATION_DISTANCE;
    private static final ForgeConfigSpec.BooleanValue INTERRUPT_FEEDBACK;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> BOSS_TAGS;
    private static final ForgeConfigSpec.BooleanValue BOSS_EXTRAS;
    private static final ForgeConfigSpec.BooleanValue BOSS_BAR;
    private static final ForgeConfigSpec.ConfigValue<String> BOSS_BAR_COLOR;
    private static final ForgeConfigSpec.DoubleValue BOSS_BAR_RANGE;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> BOSS_BAR_TAGS;
    private static final ForgeConfigSpec.BooleanValue BOSS_BAR_CAST_NAME;
    private static final ForgeConfigSpec.ConfigValue<String> PLAYER_CIRCLE;
    private static final ForgeConfigSpec.ConfigValue<String> PLAYER_CIRCLE_TAG;
    private static final ForgeConfigSpec.DoubleValue PLAYER_CIRCLE_RADIUS;
    private static final ForgeConfigSpec.IntValue PLAYER_CIRCLE_POINTS;
    private static final ForgeConfigSpec.ConfigValue<String> PLAYER_CIRCLE_LEVEL;
    private static final ForgeConfigSpec.IntValue PLAYER_LEVEL_MIN_TICKS;
    private static final ForgeConfigSpec.BooleanValue INTERRUPT_CHANNELS_ON_DAMAGE;
    private static final ForgeConfigSpec.IntValue GLOBAL_COOLDOWN;
    private static final ForgeConfigSpec.BooleanValue ADAPTIVE_ENABLED;
    private static final ForgeConfigSpec.ConfigValue<String> ADAPTIVE_TAG;
    private static final ForgeConfigSpec.IntValue MAX_LEARNED_SPELLS;
    private static final ForgeConfigSpec.IntValue ADAPTIVE_REMEMBERED;
    private static final ForgeConfigSpec.IntValue LEARNED_COOLDOWN;
    private static final ForgeConfigSpec.IntValue LEARNED_PRIORITY;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> ADAPTIVE_BLACKLIST;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> CHANNEL_IMMUNE_TAGS;
    private static final ForgeConfigSpec.BooleanValue SCROLL_LEARNING_ENABLED;
    private static final ForgeConfigSpec.ConfigValue<String> SCROLL_LEARNER_TAG;
    private static final ForgeConfigSpec.IntValue SCROLL_MAX_SPELLS;
    private static final ForgeConfigSpec.IntValue SCROLL_COOLDOWN;
    private static final ForgeConfigSpec.IntValue SCROLL_RITUAL_TICKS;
    private static final ForgeConfigSpec.BooleanValue SCROLL_REQUIRE_OWNER;
    private static final ForgeConfigSpec.DoubleValue SCROLL_SPELL_MULTIPLIER;
    private static final ForgeConfigSpec.IntValue SCROLL_COOLDOWN_MIN;
    private static final ForgeConfigSpec.IntValue SCROLL_COOLDOWN_MAX;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> SCROLL_BLACKLIST;
    private static final ForgeConfigSpec.BooleanValue PETS_DEFEND_OWNER;
    private static final ForgeConfigSpec.BooleanValue PETS_AGGRESSIVE;
    private static final ForgeConfigSpec.DoubleValue PETS_ENGAGE_RANGE;
    private static final ForgeConfigSpec.IntValue PETS_CAST_PRIORITY;
    private static final ForgeConfigSpec.DoubleValue PETS_CAST_RANGE;
    private static final ForgeConfigSpec.BooleanValue PETS_SHARE_OWNER_MANA;
    private static final ForgeConfigSpec.DoubleValue PETS_MANA_MULTIPLIER;
    private static final ForgeConfigSpec.IntValue PETS_MANA_PERCENT;
    private static final ForgeConfigSpec.ConfigValue<List<? extends String>> PETS_CAST_PRIORITY_OVERRIDES;
    private static final ForgeConfigSpec.ConfigValue<String> PETS_SPELL_SELECTION;
    private static final ForgeConfigSpec.BooleanValue BOSS_RESET_ON_ESCAPE;
    private static final ForgeConfigSpec.DoubleValue BOSS_ESCAPE_RADIUS;
    private static final ForgeConfigSpec.IntValue BOSS_ESCAPE_GRACE;
    private static final ForgeConfigSpec.BooleanValue BOSS_ALLOW_WEATHER;

    public static final ForgeConfigSpec SPEC;

    /** Set after the first invalid colour so the log does not repeat every frame. */
    private static boolean WARNED_BOSS_BAR_COLOR;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("Master switch for the whole mod.",
                        "（整个模组的总开关）").push("general");
        ENABLED = builder.define("enabled", true);
        DEBUG_LOGGING = builder.comment("Log every cast, cancellation and goal sync. Noisy, for debugging only.",
                        "（记录每次施法、打断与目标同步，很吵，仅用于调试）")
                .define("debugLogging", false);
        builder.pop();

        builder.comment("Balance knobs applied on top of the datapack values.",
                        "（在数据包数值之上叠加的平衡参数）").push("balance");
        COOLDOWN_MULTIPLIER = builder.comment("Multiplier applied to every cooldown (0 = no extra length, still at least one tick).",
                        "（所有冷却的倍率，0 表示不额外延长，仍至少 1 tick）")
                .defineInRange("cooldownMultiplier", 1.0D, 0.0D, 100.0D);
        MAX_RANGE = builder.comment("Upper bound for datapack 'range' values, in blocks.",
                        "（数据包里 range 的上限，单位：格）")
                .defineInRange("maxRange", 32.0D, 1.0D, 128.0D);
        INTERRUPT_CHANNELS_ON_DAMAGE = builder.comment(
                        "Whether taking damage interrupts a channeled (CONTINUOUS) spell.",
                        "Normal casts keep using the per spell 'interruptOnDamage' flag instead.",
                        "（受伤是否打断引导型法术；普通吟唱仍由每个法术的 interruptOnDamage 决定）")
                .define("interruptChannelsOnDamage", true);
        GLOBAL_COOLDOWN = builder.comment(
                        "Global cooldown in ticks shared by every spell of one caster (0 = off).",
                        "After any cast starts, no other spell of that caster can start for this long,",
                        "which stops a mob from dumping its whole spell list in a few seconds.",
                        "（全局冷却，单位 tick，0 表示关闭；一次施法后该施法者的所有法术都要等这么久，防止一轮爆发）")
                .defineInRange("globalCooldown", 0, 0, 400);
        builder.pop();

        builder.comment("Bosses that learn the spells of players that lose to them.",
                        "（会学习败者法术的 Boss）").push("adaptive");
        ADAPTIVE_ENABLED = builder.comment("Master switch for adaptive bosses.",
                        "Bosses also need the scoreboard tag from 'adaptiveTag'.",
                        "（总开关；Boss 还需要带上 adaptiveTag 指定的计分板标签）")
                .define("enabled", true);
        ADAPTIVE_TAG = builder.comment("Scoreboard tag that marks a boss as able to learn.",
                        "（标记“会学习”的计分板标签）")
                .define("adaptiveTag", "spellmob_adaptive");
        MAX_LEARNED_SPELLS = builder.comment("How many spells one boss may learn in total.",
                        "（一个 Boss 最多能学会几个法术；0 表示不学）")
                .defineInRange("maxLearnedSpells", 1, 0, 8);
        ADAPTIVE_REMEMBERED = builder.comment("How many spells of one player are remembered per fight.",
                        "（每场战斗最多记住一个玩家的几个法术）")
                .defineInRange("rememberedSpells", 6, 1, 16);
        LEARNED_COOLDOWN = builder.comment("Cooldown of a learned spell, in ticks.",
                        "（学会的法术的冷却，单位 tick；-1 表示跟随该法术自己的冷却）")
                .defineInRange("learnedCooldown", -1, -1, 1200);
        LEARNED_PRIORITY = builder.comment("Goal priority of a learned spell (lower runs first).",
                        "（学会的法术的 Goal 优先级，越小越先执行）")
                .defineInRange("learnedPriority", 1, 0, 9);
        ADAPTIVE_BLACKLIST = builder.comment("Spells a boss is never allowed to learn, e.g. escapes.",
                        "（永不被学会的法术 id，例如传送类）")
                .defineList("spellBlacklist",
                        List.of("irons_spellbooks:teleport", "irons_spellbooks:blood_step",
                                "irons_spellbooks:evasion"),
                        value -> value instanceof String);
        builder.pop();

        builder.comment("Tamed pets that learn spells from scrolls thrown at their feet.",
                        "（已驯服的宠物可以通过丢到脚下的法术卷轴学习法术）").push("scrollLearning");
        SCROLL_LEARNING_ENABLED = builder.comment("Master switch for scroll learning.",
                        "（总开关）")
                .define("enabled", true);
        SCROLL_LEARNER_TAG = builder.comment("Only tamed mobs carrying this scoreboard tag can learn.",
                        "（只有带这个计分板标签的已驯服生物才能学习）")
                .define("learnerTag", "spellmob_learner");
        SCROLL_MAX_SPELLS = builder.comment("How many spells one pet may learn from scrolls (0 disables learning).",
                        "（一只宠物最多能从卷轴学会几个法术，0 表示不能学）")
                .defineInRange("maxSpells", 5, 0, 16);
        SCROLL_COOLDOWN = builder.comment("Ticks a pet must wait after learning before it can learn again.",
                        "（学完一本后要等多少 tick 才能再学，36000 = 30 分钟）")
                .defineInRange("cooldown", 36000, 0, 720000);
        SCROLL_RITUAL_TICKS = builder.comment("How long the learning ritual takes, in ticks.",
                        "（学习法阵持续多少 tick，100 = 5 秒）")
                .defineInRange("ritualTicks", 100, 20, 400);
        SCROLL_REQUIRE_OWNER = builder.comment("Only the pet's owner may teach it.",
                        "（只认主人丢的卷轴）")
                .define("requireOwner", true);
        SCROLL_SPELL_MULTIPLIER = builder.comment(
                        "Learned spells reuse the spell's own cooldown times this multiplier.",
                        "The result is clamped between cooldownMin and cooldownMax.",
                        "（学会的法术冷却 = 法术自带冷却 × 该倍率，再夹在 cooldownMin 与 cooldownMax 之间）")
                .defineInRange("spellCooldownMultiplier", 2.0D, 0.1D, 10.0D);
        SCROLL_COOLDOWN_MIN = builder.comment("Lower bound for a learned spell's cooldown, in ticks.",
                        "（学会法术冷却的下限，单位 tick）")
                .defineInRange("cooldownMin", 60, 1, 1200);
        SCROLL_COOLDOWN_MAX = builder.comment("Upper bound for a learned spell's cooldown, in ticks.",
                        "（学会法术冷却的上限，单位 tick）")
                .defineInRange("cooldownMax", 600, 1, 6000);
        SCROLL_BLACKLIST = builder.comment("Spells a pet is never allowed to learn, e.g. escapes and summons.",
                        "（永不被学会的法术 id，例如传送与召唤）")
                .defineList("spellBlacklist",
                        List.of("irons_spellbooks:teleport", "irons_spellbooks:blood_step",
                                "irons_spellbooks:evasion", "irons_spellbooks:summon_vex",
                                "irons_spellbooks:summon_swords", "irons_spellbooks:summon_polar_bear",
                                "irons_spellbooks:summon_horse", "irons_spellbooks:raise_dead",
                                "irons_spellbooks:raise_hell"),
                        value -> value instanceof String);
        builder.pop();

        builder.comment("How tamed pets fight.",
                        "（已驯服宠物的战斗行为）").push("pets");
        PETS_DEFEND_OWNER = builder.comment("Pets attack whatever hurt their owner.",
                        "（主人被攻击时，附近属于他的宠物会反击攻击者）")
                .define("defendOwner", true);
        PETS_AGGRESSIVE = builder.comment("Pets also pick the nearest hostile mob on their own.",
                        "（宠物还会主动索敌最近的敌对生物）")
                .define("aggressive", false);
        PETS_ENGAGE_RANGE = builder.comment("How far a pet looks for a target, in blocks.",
                        "（宠物索敌半径，单位方块）")
                .defineInRange("engageRange", 24.0D, 4.0D, 64.0D);
        PETS_CAST_PRIORITY = builder.comment("Goal priority of a learned spell on a pet (lower runs first).",
                        "（宠物施法的 Goal 优先级，越小越先执行；默认 4 让它先近战再放法术）")
                .defineInRange("castPriority", 4, 0, 9);
        PETS_CAST_RANGE = builder.comment("How far a pet may cast, in blocks.",
                        "（宠物施法距离，单位方块）")
                .defineInRange("castRange", 16.0D, 4.0D, 48.0D);
        PETS_SHARE_OWNER_MANA = builder.comment("Pets spend their owner's mana to cast.",
                        "（宠物施法消耗主人的法力）")
                .define("shareOwnerMana", true);
        PETS_MANA_MULTIPLIER = builder.comment("Multiplier applied to the mana cost a pet pays.",
                        "（宠物施法时法力消耗的倍率）")
                .defineInRange("manaCostMultiplier", 1.0D, 0.0D, 4.0D);
        PETS_MANA_PERCENT = builder.comment("Percentage of the mana cost a pet actually pays (100 = full cost).",
                        "（宠物施法实际消耗的法力百分比，100 表示全额，0 表示免费）")
                .defineInRange("manaCostPercent", 100, 0, 400);
        PETS_CAST_PRIORITY_OVERRIDES = builder.comment("Per entity type cast priority, e.g. \"minecraft:wolf=2\" (lower runs first).",
                        "（按生物类型单独设置宠物施法优先级，例如 \"minecraft:wolf=2\"；没列出的用 castPriority）")
                .defineList("castPriorityOverrides", List.<String>of(), value -> value instanceof String);
        // A plain string on purpose: NeoForge hands a null to the validator while it
        // fills in keys that an existing config file does not have yet, and the
        // Collection#contains validator of defineInList throws a NullPointerException
        // on an immutable list. Anything that is not "priority" is treated as "smart".
        PETS_SPELL_SELECTION = builder.comment(
                        "How a pet picks which learned spell to cast: \"smart\" considers distance and the target,",
                        "\"priority\" always uses the first ready spell in learnedPriority order.",
                        "（宠物如何挑选要放的法术：smart 会看距离和目标，priority 则按 learnedPriority 顺序取第一个可用的）")
                .define("spellSelection", "smart");
        builder.pop();

        builder.comment("How bosses behave when the fight is abandoned.",
                        "（Boss 在玩家离开或团灭后的行为）").push("bosses");
        BOSS_RESET_ON_ESCAPE = builder.comment(
                        "Heal a boss back to full and drop its phase lock once no player has been near it for escapeGrace ticks.",
                        "（没有任何玩家在 escapeRadius 内持续 escapeGrace tick 后，Boss 回满血并解除阶段锁，也就是回到第一阶段）")
                .define("resetOnEscape", true);
        BOSS_ESCAPE_RADIUS = builder.comment("How far a player still counts as fighting the boss, in blocks.",
                        "（玩家离 Boss 多近才算还在交战，单位方块）")
                .defineInRange("escapeRadius", 32.0D, 8.0D, 128.0D);
        BOSS_ESCAPE_GRACE = builder.comment("How long the boss waits without players before it resets, in ticks.",
                        "（Boss 无人交战多久后重置，单位 tick；600 = 30 秒）")
                .defineInRange("escapeGrace", 600, 20, 7200);
        BOSS_ALLOW_WEATHER = builder.comment(
                        "Allow a phase show to change the weather and the time of day. Off by default: a data pack can then never disturb other players' builds.",
                        "（是否允许阶段演出修改天气与时间。默认关闭，避免数据包意外打扰别人的建筑与照明）")
                .define("allowWeatherChange", false);
        builder.pop();

        builder.comment("Filter out entities or dimensions.",
                        "（按生物或维度过滤）").push("filters");
        ENTITY_BLACKLIST = builder.comment("Entity ids that must never cast, e.g. minecraft:villager.",
                        "（永远不施法的生物 id，例如 minecraft:villager）")
                .defineList("entityBlacklist", List.<String>of(), value -> value instanceof String);
        DIMENSION_BLACKLIST = builder.comment("Dimension ids where casting is disabled, e.g. minecraft:the_nether.",
                        "（禁用施法的维度 id，例如 minecraft:the_nether）")
                .defineList("dimensionBlacklist", List.<String>of(), value -> value instanceof String);
        builder.pop();

        builder.comment("Keep the names of hand picked mobs from being changed by players.",
                        "（保护指定生物的名字不被玩家改动）").push("protection");
        PROTECTED_TAGS = builder.comment(
                        "Mobs carrying any of these scoreboard tags keep their current name:",
                        "a name tag cannot overwrite it. Only operators can rename them when allowOpsRename is true.",
                        "（带这些计分板标签的生物会保留当前名字，命名牌无法覆盖；allowOpsRename 为 true 时仅 OP 可以改名）")
                .defineList("protectedTags", List.<String>of(), value -> value instanceof String);
        ALLOW_OPS_RENAME = builder.comment("Let players with permission level 2 rename name-protected mobs anyway.",
                        "（允许权限等级 2 的玩家重命名受保护的生物）")
                .define("allowOpsRename", true);
        CHANNEL_IMMUNE_TAGS = builder.comment(
                        "Mobs carrying any of these scoreboard tags never lose a channeled spell to damage.",
                        "Tag immunity takes precedence over interruptChannelsOnDamage.",
                        "（带这些计分板标签的生物不会因受伤中断引导；标签免疫优先于 interruptChannelsOnDamage）")
                .defineList("channelImmuneTags", List.of("spellmob_boss"), value -> value instanceof String);
        builder.pop();

        builder.comment("Purely cosmetic feedback for mob casting. Every effect can be turned off.",
                        "（生物施法的纯表现效果，所有效果都可以关闭）").push("presentation");
        PRESENTATION_ENABLED = builder.comment("Draw the casting circle and show interrupt feedback.",
                        "（绘制施法法阵并显示中断反馈）")
                .define("enabled", true);
        PRESENTATION_POINTS = builder.comment("Particles per casting circle ring, 0 disables the circle (0 - 128).",
                        "Values below 6 are barely visible, 8 - 48 is the useful range.",
                        "（法阵每圈的点数，0 表示不画法阵，范围 0 - 128；小于 6 基本看不见，常用 8 - 48）")
                .defineInRange("points", 24, 0, 128);
        BOSS_POINTS = builder.comment("Particles per boss ring, 0 disables the boss ring (0 - 128).",
                        "Boss casters also pulse extra dust rings outward while they channel.",
                        "（Boss 圆环每圈的点数，0 表示不画 Boss 圆环，范围 0 - 128；Boss 吟唱时还会向外扩散尘环脉冲）")
                .defineInRange("bossPoints", 32, 0, 128);
        RING_SCALE = builder.comment("Multiplier applied to the casting circle radius.",
                        "（施法法阵半径的倍率）")
                .defineInRange("ringScale", 1.0D, 0.25D, 4.0D);
        PRESENTATION_DISTANCE = builder.comment("Only players within this many blocks receive the particles.",
                        "（只有这个距离内的玩家会收到粒子）")
                .defineInRange("distance", 24.0D, 4.0D, 64.0D);
        INTERRUPT_FEEDBACK = builder.comment("Smoke puff and extinguish sound when a cast is interrupted.",
                        "（施法被打断时冒烟并播放熄灭音效）")
                .define("interruptFeedback", true);
        BOSS_TAGS = builder.comment("Mobs carrying any of these scoreboard tags use the boss effects.",
                        "Boss casters get a second, larger circle under their feet.",
                        "（带有任一这些计分板标签的生物使用 Boss 特效；Boss 施法者脚下会多一圈更大的外环并周期性脉冲）")
                .defineList("bossTags", List.of("spellmob_boss"), value -> value instanceof String);
        BOSS_EXTRAS = builder.comment("Boss casters also pulse extra dust rings outward every 10 ticks.",
                        "（Boss 施法者还会每 10 tick 向外扩散一圈脉冲尘环）")
                .define("bossExtras", true);
        BOSS_BAR = builder.comment("Show a boss bar above casters that carry one of 'bossBarTags'.",
                        "Independent from 'enabled', so the particles can stay off while the bar is on.",
                        "（为带有 bossBarTags 标签的施法者显示 Boss 血条；与 enabled 相互独立，可以只开血条不开法阵）")
                .define("bossBar", false);
        BOSS_BAR_COLOR = builder.comment("Boss bar colour: pink, blue, red, green, yellow, purple or white.",
                        "（Boss 血条颜色：pink / blue / red / green / yellow / purple / white）")
                .define("bossBarColor", "white");
        BOSS_BAR_RANGE = builder.comment("Players within this many blocks see the boss bar.",
                        "（这个距离内的玩家能看到 Boss 血条）")
                .defineInRange("bossBarRange", 48.0D, 8.0D, 128.0D);
        BOSS_BAR_TAGS = builder.comment("Mobs carrying any of these scoreboard tags get a boss bar.",
                        "Empty means every mob with casting rules gets one.",
                        "（带有任一这些计分板标签的生物显示 Boss 血条；留空表示所有配置了施法规则的生物都显示）")
                .defineList("bossBarTags", List.of("spellmob_boss"), value -> value instanceof String);
        BOSS_BAR_CAST_NAME = builder.comment(
                        "Append 'casting <spell>' to the boss bar name while the mob is casting.",
                        "Turn this off to keep the plain mob name, for example when the bar is only a health display.",
                        "（施法时在血条名字后面显示“正在施放 xxx”；关掉后只显示生物名字）")
                .define("bossBarCastName", true);
        PLAYER_CIRCLE = builder.comment(
                        "Draw the casting circle under players too: off, all or tag.",
                        "'tag' only affects players carrying 'playerCircleTag'.",
                        "（玩家施法时也在脚下画法阵：off 关闭 / all 所有玩家 / tag 仅带 playerCircleTag 标签的玩家）")
                .define("playerCircle", "off");
        PLAYER_CIRCLE_TAG = builder.comment("Scoreboard tag used by playerCircle=tag.",
                        "（playerCircle=tag 时生效的计分板标签）")
                .define("playerCircleTag", "spellmob_aura");
        PLAYER_CIRCLE_RADIUS = builder.comment("Player circle radius in blocks (0.4 - 1.5).",
                        "（玩家法阵半径，0.4–1.5 格）")
                .defineInRange("playerCircleRadius", 0.75D, 0.4D, 1.5D);
        PLAYER_CIRCLE_POINTS = builder.comment("Dust points on the player circle, 8 - 24.",
                        "Every 2 ticks are drawn, so this is also the packet budget.",
                        "（玩家法阵的尘点数 8–24；每 2 tick 画一次，这个数字也是包量上限）")
                .defineInRange("playerCirclePoints", 16, 8, 24);
        PLAYER_CIRCLE_LEVEL = builder.comment(
                        "Show the spell level above the player's head: roman, arabic or off.",
                        "（在玩家头顶显示法术等级：roman 罗马数字 / arabic 阿拉伯数字 / off 关闭）")
                .define("playerCircleLevel", "roman");
        PLAYER_LEVEL_MIN_TICKS = builder.comment(
                        "Minimum ticks the level label stays visible, so instant spells do not flash.",
                        "（等级数字的最短显示时间，避免瞬发法术一闪就没）")
                .defineInRange("playerLevelMinTicks", 10, 0, 100);
        builder.pop();

        builder.comment("Species wide rules kept in this file instead of a data pack.",
                        "（写在本文件而不是数据包里的物种级规则）").push("species");
        EXTRA_RULES = builder.comment(
                        "Species wide casting rules defined here instead of in a data pack.",
                        "Each entry is one JSON object on a single line, e.g.",
                        "  {\"entity\":\"minecraft:cow\",\"goals\":[{\"spell\":\"irons_spellbooks:fireball\",\"level\":1}]}",
                        "The schema is the one of data/<namespace>/spell_casters/<entity>.json minus 'variants'.",
                        "When a data pack also defines the entity type, the data pack wins and this entry is ignored.",
                        "（每条是单行 JSON 对象；schema 与 data/<命名空间>/spell_casters/<实体>.json 相同但不含 variants；",
                        "  同一物种在数据包里也存在时以数据包为准，这条会被忽略）")
                .defineList("extraRules", List.<String>of(), value -> value instanceof String);
        builder.pop();

        SPEC = builder.build();
    }

    private SpellMobConfig() {
    }

    private static boolean ready() {
        return SPEC.isLoaded();
    }

    public static boolean enabled() {
        return !ready() || ENABLED.get();
    }

    public static boolean debugLogging() {
        return ready() && DEBUG_LOGGING.get();
    }

    public static double cooldownMultiplier() {
        return ready() ? COOLDOWN_MULTIPLIER.get() : 1.0D;
    }

    public static double maxRange() {
        return ready() ? MAX_RANGE.get() : 32.0D;
    }

    /** @return the global cooldown in ticks shared by every spell of one caster, 0 when disabled */
    public static int globalCooldownTicks() {
        return ready() ? Math.max(0, GLOBAL_COOLDOWN.get()) : 0;
    }

    /** @return whether bosses may learn spells from players that lose to them */
    public static boolean adaptiveEnabled() {
        return ready() && ADAPTIVE_ENABLED.get();
    }

    /** @return the scoreboard tag that marks a boss as able to learn */
    public static String adaptiveTag() {
        return ready() ? ADAPTIVE_TAG.get() : "spellmob_adaptive";
    }

    /** @return how many spells one boss may learn in total */
    public static int maxLearnedSpells() {
        return ready() ? MAX_LEARNED_SPELLS.get() : 1;
    }

    /** @return how many spells of one player are remembered per fight */
    public static int adaptiveRememberedSpells() {
        return ready() ? ADAPTIVE_REMEMBERED.get() : 6;
    }

    /** @return cooldown of a learned spell, in ticks */
    public static int learnedCooldownTicks() {
        return ready() ? LEARNED_COOLDOWN.get() : -1;
    }

    /** @return goal priority of a learned spell */
    public static int learnedPriority() {
        return ready() ? LEARNED_PRIORITY.get() : 1;
    }

    /**
     * @param spellId the spell a boss would learn
     * @return true when the blacklist forbids learning that spell
     */
    public static boolean isAdaptiveBlacklisted(ResourceLocation spellId) {
        if (!ready()) {
            return false;
        }
        String name = spellId.toString();
        for (String entry : ADAPTIVE_BLACKLIST.get()) {
            if (entry != null && entry.equals(name)) {
                return true;
            }
        }
        return false;
    }

    public static boolean scrollLearningEnabled() {
        return ready() && SCROLL_LEARNING_ENABLED.get();
    }

    public static String scrollLearnerTag() {
        return ready() ? SCROLL_LEARNER_TAG.get() : "spellmob_learner";
    }

    public static int scrollMaxSpells() {
        return ready() ? SCROLL_MAX_SPELLS.get() : 5;
    }

    public static int scrollCooldownTicks() {
        return ready() ? SCROLL_COOLDOWN.get() : 36000;
    }

    public static int scrollRitualTicks() {
        return ready() ? SCROLL_RITUAL_TICKS.get() : 100;
    }

    public static boolean scrollRequireOwner() {
        return !ready() || SCROLL_REQUIRE_OWNER.get();
    }

    public static boolean isScrollBlacklisted(ResourceLocation spellId) {
        if (!ready()) {
            return false;
        }
        String name = spellId.toString();
        for (String entry : SCROLL_BLACKLIST.get()) {
            if (entry != null && entry.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Cooldown of a spell learned from a scroll, derived from the spell's own cooldown so a
     * summons-heavy pack cannot turn a pet into a machine gun.
     *
     * @param spellCooldownSeconds the spell's own cooldown
     * @return the clamped cooldown in ticks
     */
    public static int learnedSpellCooldown(int spellCooldownSeconds) {
        if (!ready()) {
            return Math.max(60, spellCooldownSeconds * 40);
        }
        double scaled = spellCooldownSeconds * 20.0D * SCROLL_SPELL_MULTIPLIER.get();
        int min = SCROLL_COOLDOWN_MIN.get();
        int max = SCROLL_COOLDOWN_MAX.get();
        return (int) Math.max(min, Math.min(max, Math.round(scaled)));
    }

    public static boolean defendOwner() {
        return !ready() || PETS_DEFEND_OWNER.get();
    }

    public static boolean petsAggressive() {
        return ready() && PETS_AGGRESSIVE.get();
    }

    public static double petEngageRange() {
        return ready() ? PETS_ENGAGE_RANGE.get() : 24.0D;
    }

    public static int petCastPriority() {
        return ready() ? PETS_CAST_PRIORITY.get() : 4;
    }

    /**
     * Resolves the cast priority of one pet type: {@code castPriorityOverrides} wins over the global
     * {@code castPriority}, entries look like {@code minecraft:wolf=2} or {@code minecraft:wolf:2}.
     *
     * @param type the entity type of the pet, may be {@code null}
     * @return the goal priority to use
     */
    public static int petCastPriority(@Nullable EntityType<?> type) {
        int fallback = petCastPriority();
        if (type == null || !ready()) {
            return fallback;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        if (id == null) {
            return fallback;
        }
        for (String entry : PETS_CAST_PRIORITY_OVERRIDES.get()) {
            int separator = Math.max(entry.lastIndexOf('='), entry.lastIndexOf(':'));
            if (separator <= 0) {
                continue;
            }
            ResourceLocation key = ResourceLocation.tryParse(entry.substring(0, separator).trim());
            if (!id.equals(key)) {
                continue;
            }
            try {
                return Math.max(0, Math.min(9, Integer.parseInt(entry.substring(separator + 1).trim())));
            } catch (NumberFormatException exception) {
                Logs.warn("pets.castPriorityOverrides: '{}' is not a number, ignoring", entry);
                return fallback;
            }
        }
        return fallback;
    }

    public static double petCastRange() {
        return ready() ? PETS_CAST_RANGE.get() : 16.0D;
    }

    /**
     * Whether pets pick their next learned spell by looking at the situation instead of always
     * taking the first ready spell in priority order.
     *
     * @return true when {@code pets.spellSelection} is {@code smart}
     */
    public static boolean petSmartSelection() {
        // Tolerant on purpose: unknown or blank values fall back to smart instead of failing.
        return !ready() || !"priority".equalsIgnoreCase(PETS_SPELL_SELECTION.get() == null ? "" : PETS_SPELL_SELECTION.get().trim());
    }

    public static boolean bossResetOnEscape() {
        return !ready() || BOSS_RESET_ON_ESCAPE.get();
    }

    public static double bossEscapeRadius() {
        return ready() ? BOSS_ESCAPE_RADIUS.get() : 32.0D;
    }

    public static int bossEscapeGrace() {
        return ready() ? BOSS_ESCAPE_GRACE.get() : 600;
    }

    public static boolean allowPhaseWeather() {
        return ready() && BOSS_ALLOW_WEATHER.get();
    }

    public static boolean shareOwnerMana() {
        return !ready() || PETS_SHARE_OWNER_MANA.get();
    }

    public static double petManaCostMultiplier() {
        return ready() ? PETS_MANA_MULTIPLIER.get() : 1.0D;
    }

    public static int petManaCostPercent() {
        return ready() ? PETS_MANA_PERCENT.get() : 100;
    }

    public static boolean isEntityBlacklisted(ResourceLocation id) {
        return ready() && contains(ENTITY_BLACKLIST.get(), id);
    }

    public static boolean isDimensionBlacklisted(ResourceLocation id) {
        return ready() && contains(DIMENSION_BLACKLIST.get(), id);
    }

    /** @return the configured species rules, one single line JSON object per entry */
    public static List<String> extraRules() {
        if (!ready()) {
            return List.of();
        }
        List<String> entries = new ArrayList<>();
        for (String value : EXTRA_RULES.get()) {
            if (value != null && !value.isBlank()) {
                entries.add(value);
            }
        }
        return entries;
    }

    /** @return whether operators may rename name-protected mobs */
    public static boolean allowOpsRename() {
        return !ready() || ALLOW_OPS_RENAME.get();
    }

    /** @return whether the casting circle and interrupt feedback are drawn */
    public static boolean presentationEnabled() {
        return !ready() || PRESENTATION_ENABLED.get();
    }

    /** @return dust dots per casting circle ring, 0 disables the circle */
    public static int presentationPoints() {
        return ready() ? PRESENTATION_POINTS.get() : 24;
    }

    /** @return dust dots per boss ring, 0 disables the boss ring */
    public static int bossPoints() {
        return ready() ? BOSS_POINTS.get() : 32;
    }

    /** @return multiplier applied to the casting circle radius */
    public static double ringScale() {
        return ready() ? RING_SCALE.get() : 1.0D;
    }

    /** @return radius in blocks inside which players receive casting particles */
    public static double presentationDistance() {
        return ready() ? PRESENTATION_DISTANCE.get() : 24.0D;
    }

    /** @return whether an interrupted cast shows a smoke puff and a sound */
    public static boolean interruptFeedback() {
        return !ready() || INTERRUPT_FEEDBACK.get();
    }

    /**
     * @param entity the casting entity
     * @return true when the entity carries one of the configured boss tags
     */
    public static boolean isBossCaster(Entity entity) {
        if (!ready() || entity == null) {
            return false;
        }
        List<? extends String> tags = BOSS_TAGS.get();
        if (tags.isEmpty()) {
            return false;
        }
        for (String tag : tags) {
            if (entity.getTags().contains(tag)) {
                return true;
            }
        }
        return false;
    }

    /** @return whether the boss circle adds the periodic pulse rings and the finishing blast */
    public static boolean bossExtras() {
        return !ready() || BOSS_EXTRAS.get();
    }

    /** @return whether casters carrying {@link #bossBarTags()} show a boss bar */
    public static boolean bossBarEnabled() {
        return ready() && BOSS_BAR.get();
    }

    /** @return radius in blocks inside which players see the boss bar */
    public static double bossBarRange() {
        return ready() ? BOSS_BAR_RANGE.get() : 48.0D;
    }

    /** @return whether the boss bar name shows the spell the mob is currently casting */
    public static boolean bossBarCastName() {
        return !ready() || BOSS_BAR_CAST_NAME.get();
    }

    /** @return {@code off}, {@code all} or {@code tag}; unknown values fall back to {@code off} */
    public static String playerCircleMode() {
        if (!ready()) {
            return "off";
        }
        String value = PLAYER_CIRCLE.get();
        if (value == null) {
            return "off";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("all") || normalized.equals("tag") ? normalized : "off";
    }

    /** @return the scoreboard tag required by {@code playerCircle=tag} */
    public static String playerCircleTag() {
        if (!ready()) {
            return "spellmob_aura";
        }
        String value = PLAYER_CIRCLE_TAG.get();
        return value == null || value.isBlank() ? "spellmob_aura" : value.trim();
    }

    /** @return player circle radius in blocks */
    public static double playerCircleRadius() {
        return ready() ? PLAYER_CIRCLE_RADIUS.get() : 0.75D;
    }

    /** @return dust points on the player circle */
    public static int playerCirclePoints() {
        return ready() ? PLAYER_CIRCLE_POINTS.get() : 16;
    }

    /** @return {@code roman}, {@code arabic} or {@code off} */
    public static String playerLevelStyle() {
        if (!ready()) {
            return "roman";
        }
        String value = PLAYER_CIRCLE_LEVEL.get();
        if (value == null) {
            return "roman";
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("arabic") || normalized.equals("off") ? normalized : "roman";
    }

    /** @return minimum ticks the level label stays visible */
    public static int playerLevelMinTicks() {
        return ready() ? PLAYER_LEVEL_MIN_TICKS.get() : 10;
    }

    /**
     * @param entity the casting entity
     * @return true when the entity should get a boss bar (an empty tag list matches every caster)
     */
    public static boolean isBossBarCaster(Entity entity) {
        if (!ready() || entity == null) {
            return false;
        }
        List<? extends String> tags = BOSS_BAR_TAGS.get();
        if (tags.isEmpty()) {
            return true;
        }
        for (String tag : tags) {
            if (tag != null && entity.getTags().contains(tag)) {
                return true;
            }
        }
        return false;
    }

    /** @return the configured boss bar colour, falling back to white when the value is unknown */
    public static BossEvent.BossBarColor bossBarColor() {
        String raw = ready() ? BOSS_BAR_COLOR.get() : "white";
        if (raw == null) {
            return BossEvent.BossBarColor.WHITE;
        }
        try {
            return BossEvent.BossBarColor.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            if (!WARNED_BOSS_BAR_COLOR) {
                WARNED_BOSS_BAR_COLOR = true;
                Logs.warn("Unknown presentation.bossBarColor '{}', using white", raw);
            }
            return BossEvent.BossBarColor.WHITE;
        }
    }

    /**
     * @param entity the entity a name tag is being used on
     * @return true when the entity carries one of the configured protected tags
     */
    public static boolean isNameProtected(Entity entity) {
        if (!ready()) {
            return false;
        }
        for (String tag : PROTECTED_TAGS.get()) {
            if (tag != null && !tag.isEmpty() && entity.getTags().contains(tag)) {
                return true;
            }
        }
        return false;
    }

    /** @return whether damage interrupts a channeled (CONTINUOUS) spell */
    public static boolean interruptChannelsOnDamage() {
        return !ready() || INTERRUPT_CHANNELS_ON_DAMAGE.get();
    }

    /**
     * @param entity the channeling entity
     * @return true when the entity carries a tag that makes its channels uninterruptible
     */
    public static boolean isChannelImmune(Entity entity) {
        if (!ready()) {
            return false;
        }
        for (String tag : CHANNEL_IMMUNE_TAGS.get()) {
            if (tag != null && !tag.isEmpty() && entity.getTags().contains(tag)) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(List<? extends String> values, ResourceLocation id) {
        String needle = id.toString();
        for (String value : values) {
            if (value.equals(needle)) {
                return true;
            }
        }
        return false;
    }
}
