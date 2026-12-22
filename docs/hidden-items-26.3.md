# Java 26.3 隐藏物品与词条设计

## 可以直接采用的结论

本次已实现「磁力棒」。它使用 `minecraft:debug_stick`，加上独立的 `minecraft:custom_data` 标记与可翻译名称。服务端同时检查标记、玩家词条、主手和抓取目标。原版调试棒仍由原版执行权限检查、选择属性和修改属性。给普通调试棒在铁砧上改名，只会改变显示名称。

将来做类似道具时，若只需要原版物品的外观，可以用普通物品承载 `minecraft:item_model` 和专属标记。这样更适合屏障、结构方块、命令方块等有放置行为或操作员权限要求的物品。模型可以借用，权限检查照旧。参见 [Java 1.21.2 的物品模型组件说明](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-2)。

## 实际枚举结果

在本项目的 Minecraft 26.3 原版 JAR 和默认功能开关下，离线加载原版数据、标签和动态注册表，通过 `CreativeModeTabs.tryRebuildTabContents` 分别以普通视图、操作员视图生成各标签页。以物品 ID 去重，排除空气。不同药水、附魔和光照等级共用 ID 时只算一次。未加载整合包的其他模组或自定义数据包。

| 分组 | 数量 | 说明 |
|---|---:|---|
| 普通创造物品栏可见 | 1,623 | 包含部分生存难以获取的物品 |
| 开启操作员物品栏后额外可见 | 12 | 游戏要求相应权限和选项 |
| 两者均未列出 | 22 | 包含地图、书等依赖内容数据的物品 |
| 默认启用的非空气物品 | 1,657 | 普通创造栏之外共 34 个 ID |

“未列出”仅表示该界面不展示，不能由此判断生存能否获得。例如成书可以由玩家签名产生，探险地图也有游戏内获取途径。[官方 1.19.3 更新说明](https://feedback.minecraft.net/hc/en-us/articles/11280166737293-Minecraft-Java-Edition-1-19-3)介绍了操作员物品页和两种 Boss 刷怪蛋的限制。这里的计数直接来自本地 26.3，版本背景见 [Java 26.3 发布说明](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-3)。

### 12 个操作员物品

下表省略 `minecraft:` 前缀。

| 物品 | ID | 做词条的建议 |
|---|---|---|
| 调试棒 | `debug_stick` | 已用作磁力棒。只拦截带标记的那一根 |
| 光源方块 | `light` | 借用图标制作可调亮度的照明器 |
| 屏障 | `barrier` | 临时脚下踏板，禁止掉落，限时清理 |
| 结构空位 | `structure_void` | 在建造预览中标出保留不填的位置 |
| 拼图方块 | `jigsaw` | 选择连接面，辅助拼接道路、楼梯和铁路 |
| 结构方块 | `structure_block` | 只取外观，存储小范围蓝图，按真实材料施工 |
| 测试方块、测试实例方块 | `test_block`、`test_instance_block` | 只取外观，作为起终点标记 |
| 三种命令方块、命令方块矿车 | `command_block`、`chain_command_block`、`repeating_command_block`、`command_block_minecart` | 只取外观，不发放可执行的方块或矿车 |

### 22 个未列入两种物品栏的 ID

- 知识之书 `knowledge_book`、石化橡木台阶 `petrified_oak_slab`、成书 `written_book`、末影龙刷怪蛋 `ender_dragon_spawn_egg`、凋灵刷怪蛋 `wither_spawn_egg`。
- 17 个地图 ID 包括 `filled_map`、`abandoned_camp_map`、`buried_ancient_city_map`、`buried_mineshaft_map`、`buried_treasure_map`、`buried_trial_chambers_map`、`desert_pyramid_map`、`desert_village_map`、`jungle_pyramid_map`、`ocean_monument_map`、`plains_village_map`、`savanna_village_map`、`snowy_village_map`、`swamp_hut_map`、`taiga_village_map`、`warm_ocean_ruins_map`、`woodland_mansion_map`。

## 最值得试的玩法

以下仅为候选，未加入抽取池。

| 候选词条 | 外观来源 | 玩法 | 需要处理的细节 |
|---|---|---|---|
| 缺料清单 | 知识之书 | 选择一个已揭开的棋盘物品，自动拆出背包还缺的原料，收集时逐项划掉 | 多配方可切换，不揭示隐藏目标 |
| 面包屑 | 光源方块 | 在矿洞每走 8 格留下一个小光点，沿原路返回时依次熄灭 | 优先使用个人渲染，不写世界光照 |
| 凌空一踏 | 屏障 | 在空中按键，脚下生成一格存在 3 秒的踏板，每次落地补充一次 | 需服务端判定碰撞并保证清除，不能掉落真屏障 |
| 蓝图师 | 结构方块 | 框选最多 5×5×5 的结构，消耗背包材料原样搭建 | 过滤容器、方块实体和不可破坏方块 |
| 接轨 | 拼图方块 | 标记两端，自动预览一条铁路路线，确认后消耗铁轨铺设 | 按坡度和弯道检查连通性 |
| 石化 | 石化橡木台阶 | 用指定道具使一小片木质建筑临时防火 | 记录原状态，恢复时保留玩家后续修改 |
| 里程碑 | 测试方块 | 标记起终点，走过终点显示用时、路程和最高速度 | 可搭配 Bhop、水上漂和翻越竞速 |
| 探险图册 | 探险地图 | 获得一本可以装入多张探险地图的图册，滚轮切换当前地图 | 保留真实地图 ID 和维度，避免无效空地图 |

首选「缺料清单」和「面包屑」。前者可复用拆解台与鼠标的配方逻辑，后者可以在没有现成出口时帮助玩家原路返回。两者都无需授予操作员权限。
