# 怪物施法测试包（1.21.1 / SpellMob 2.2.1）

放进存档的 `datapacks/` 后执行 `/reload`，然后按下面的标签给生物打标记。
所有规则都靠标签识别，**没有打标签的同种生物行为不变**。

## 一次性准备

```mcfunction
/reload
```

打标签 + 重排 AI（`resync` 让新规则立刻生效，不改生物已有的血量）：

```mcfunction
/summon minecraft:zombie ~ ~ ~ {Tags:["spellmob_test_basic"]}
/summon minecraft:zombie ~ ~ ~ {Tags:["spellmob_test_filters"]}
/summon minecraft:zombie ~ ~ ~ {Tags:["spellmob_test_group"]}
/summon minecraft:skeleton ~ ~ ~ {Tags:["spellmob_test_long"]}
/summon minecraft:husk ~ ~ ~ {Tags:["spellmob_test_phase"],CustomName:'"霜牙"'}
/summon minecraft:iron_golem ~ ~ ~ {Tags:["spellmob_test_adaptive"],CustomName:'"守望者"'}
/summon minecraft:wolf ~ ~ ~ {CustomName:'"Bryan"'}
/summon minecraft:pillager ~ ~ ~ {Tags:["spellmob_test_drops"]}
/summon minecraft:blaze ~ ~ ~ {Tags:["spellmob_test_channel"]}
/summon minecraft:wither_skeleton ~ ~ ~ {Tags:["spellmob_test_world"]}
```

如果生物是之前就刷出来的：

```mcfunction
/spellmob resync @e[tag=spellmob_test_basic]
/spellmob info @e[tag=spellmob_test_basic,limit=1]
```

## 各项怎么测

| 标签 / 生物 | 看什么 |
| --- | --- |
| `spellmob_test_basic`（僵尸） | 追到 16 格内开始放火球；`/spellmob info` 能看到冷却与正在吟唱的法术 |
| `spellmob_test_filters`（僵尸） | 只对玩家放尖牙；给玩家打上 `spellmob_test_immune` 后它就不再瞄准你 |
| `spellmob_test_group`（僵尸） | 火球和冰锥共享冷却组，会交替施放而不是一起放 |
| `spellmob_test_long`（骷髅） | 长吟唱：前 2 秒有前摇粒子、身体硬转目标，然后才射出闪雷/音爆 |
| `spellmob_test_phase`（尸壳） | 打到半血：播标题/震屏/冲击波/击退、召唤 2 只尸壳、血条变红并改名；一阶段没有血条 |
| `spellmob_test_adaptive`（铁傀儡） | 你在它 32 格内放几个法术、然后被它打死；复活后再靠近，它会随机学一个你放过的法术 |
| `Bryan`（狼） | 命名后就会放尖牙；驯服后喂法术卷轴（丢在地上）能学新法术 |
| `spellmob_test_drops`（掠夺者） | 死亡时掉 2–5 绿宝石，50% 额外掉铁锭 |
| `spellmob_test_channel`（烈焰人） | 引导法术每 10 tick 重放一次，结束才进冷却 |
| `spellmob_test_world`（凋灵骷髅） | 白天只放火球，夜里放凋灵之首；泡进水里才放冰锥 |

## 需要改配置才生效的项

- 血条颜色/名字：数据包里已用 `bossBar: true` 覆盖开关，颜色默认白；想全局改色改 `presentation.bossBarColor`。
- 阶段演出里的天气/时间：这次没启用；要测的话在 `onPhase` 里加 `weather`/`time`，并把 `[bosses] allowWeatherChange` 设为 `true`。
- 学来的法术放不出来：把 `[adaptive] learnedPriority` 调到 `0`（本包里的铁傀儡已经关了近战 `disableAttackGoals`，通常不需要）。

## 清理

```mcfunction
/datapack disable "file/spellmob_test"
```
