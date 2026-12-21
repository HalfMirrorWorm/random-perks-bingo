# Random Perks Bingo（随机词条 Bingo 扩展）

这是一个为 [Yet Another Bingo](https://modrinth.com/mod/yet-another-minecraft-bingo) 加入局内随机词条的 Fabric 扩展。**队伍拿下一格，每位在线队员各自三选一。每新连成一条线，大家再各选一个特质。** 队友可以分工，一人靠「连锁挖矿」收集矿石，另一人用「二段跳」赶路。选到「转移」特质，还能把多余的选择机会送给队友。

当前维护的 `main` 和 `26.3` 分支面向 **Minecraft 26.3**，Mod 版本为 **0.1.9**。本版共定义 **154 项**，包括 7 个流派的 141 个词条和 13 个灰色特质，支持简体中文和英文。

[下载与安装](#下载与安装) · [版本对照](#版本对照) · [开局与按键](#开局与按键) · [词条与特质](#词条与特质) · [管理员指令](#管理员指令) · [构建与测试](#构建与测试)

## 下载与安装

**0.1.9 需要客户端和服务端同步更新。** 0.1.8 客户端无法加入新版服务器。升级前请先关闭游戏和服务器，移除旧版 JAR，保留已有存档和配置。

**玩 Minecraft 26.3 请选 `26.3` 分支构建。** [Releases 中的 v0.1.5](https://github.com/HalfMirrorWorm/random-perks-bingo/releases/tag/v0.1.5) 对应 Minecraft 1.21.6～1.21.8。不同游戏版本的分支可能使用相同的 Mod 版本号，选包时先核对 Minecraft 版本。

1. 登录 GitHub，打开 [Build & Release](https://github.com/HalfMirrorWorm/random-perks-bingo/actions/workflows/build.yml?query=branch%3A26.3)，进入最近一次成功的 `26.3` 构建，在页面底部 **Artifacts** 下载 `mod-jar` 并解压。也可以[从源码构建](#构建与测试)。
2. 准备 Java 25，为 Minecraft 26.3 的[客户端](https://fabricmc.net/use/installer/)和[服务端](https://fabricmc.net/use/server/)安装 Fabric Loader。按照下表准备与游戏版本匹配的依赖。
3. 关闭游戏和服务器，将 Fabric API、Fabric Language Kotlin、Yet Another Bingo 和 `random-perks-bingo-0.1.9.jar` 一起放进各自的 `mods` 目录。每个模组只保留一个版本。
4. 启动服务器，用装有**同一份扩展 JAR** 的客户端加入。服务端会在登录阶段检查扩展版本。客户端缺少扩展或版本号不符时，登录界面会显示原因。

### Minecraft 26.3 依赖

| 组件 | 当前分支构建使用的版本 |
| --- | --- |
| Java | 25 |
| [Fabric Loader](https://fabricmc.net/use/installer/) | `0.19.5` |
| [Fabric API](https://modrinth.com/mod/fabric-api) | `0.161.0+26.3` |
| [Fabric Language Kotlin](https://modrinth.com/mod/fabric-language-kotlin) | `1.13.11+kotlin.2.3.21` |
| [Yet Another Bingo](https://modrinth.com/mod/yet-another-minecraft-bingo) | `2.15.0+mc26.3` |

「开摆」需要同时安装 [Nature's Compass](https://modrinth.com/mod/natures-compass) 和 [Explorer's Compass](https://modrinth.com/mod/explorers-compass)。缺少其中任意一个时，该词条会从抽取池和百科中隐藏，因此游戏里可能只显示 153 项。

## 版本对照

下表列出各分支的 Minecraft 适配范围和编译所用的 Bingo 版本。后面的玩法、按键和命令以 `26.3` 分支为准。旧版玩家可以打开对应分支获取源码。

| Minecraft | 源码分支 | 编译用 Yet Another Bingo | Java | 扩展版本 |
| --- | --- | --- | --- | --- |
| 26.3.x | [26.3](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/26.3) / [main](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/main) | `2.15.0+mc26.3` | 25 | 0.1.9 |
| 26.2.x | [26.2](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/26.2) | `2.15.0+mc26.2` | 25 | 0.1.5 |
| 26.1.x | [26.1](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/26.1) | `2.15.0+mc26.1` | 25 | 0.1.5 |
| 1.21.11 | [1.21.11](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/1.21.11) | `2.9.7+mc1.21.11` | 21 | 0.1.5 |
| 1.21.9～1.21.10 | [1.21.10](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/1.21.10) | `2.9.6+mc1.21.9` | 21 | 0.1.5 |
| 1.21.6～1.21.8 | [1.21.8](https://github.com/HalfMirrorWorm/random-perks-bingo/tree/1.21.8) | `2.9.6+mc1.21.7` | 21 | 0.1.5 |

## 开局与按键

在 Bingo 大厅的「游戏模式」面板开启「随机词条」。默认开启，和「物品占领」互斥。在大厅开启其中一项会关闭另一项。每局开始时读取一次开关，局中调整从下一局生效。

| 默认按键 | 用途 |
| --- | --- |
| `X` | 按获得顺序打开下一次选择。开局先选特质，再按一次 `X` 打开普通三选一。 |
| `V` | 按队伍、玩家查看已获得的词条。点击自己的贮藏词条发动效果，电池每亮一格代表还可用一次。未建立共鸣时，点击「共鸣」可重新选择队友。 |
| `K` | 打开词条百科，按名称、中文名称拼音或首字母、描述、ID 搜索。可结合流派与收集、主动使用、净化条件筛选。已获得的词条会高亮显示。 |
| `Esc` | 暂时关闭选择界面，保留尚未使用的选择机会。 |

按键可在「选项 → 按键控制 → 随机词条 Bingo」中修改。卡片文字显示省略号时，鼠标悬停即可阅读完整说明。特质、净化和升华界面可用滚轮或拖动滚动条浏览。

### 0.1.9 的操作与状态

- 「趴下」是蓝色疾风词条。站在地面连续按 4 次潜行键进入爬行，再按同样的组合退出。相邻两次按下间隔不超过半秒，长按只算一次。退出时头顶空间不足会继续爬行或潜行，移到宽敞处后自动起身。空中潜行键仍可触发「冲刺」。
- 「导航仪」是紫色秘藏词条。获得后自动寻找当前维度 1024 格内最近的结构，以首个结构部件的中心为目标。只有持有者能看到青色地面箭头，靠近后变为金色。`V` 页显示目标名称、距离和高低差。
- 路线只规划脚边已加载的约 24 格地形，随移动重新计算。金色圆环标记目标的水平位置。遇到地下结构、峭壁或封闭空间时，请结合高低差自行寻找入口。多人游戏需使用包含「导航仪」的同一构建。
- 移除「逆转时间」及其地形记录、玩家和容器快照。旧存档中已获得的该词条不再生效，待选位置在打开时尝试补位。历史回顾和统计保留旧名称。
- 「专精」「专研」在刷新时就应用保底。候选没有变化时不扣刷新次数。
- `V` 页可勾选「仅显示可用」。队伍和成员分别横向翻页。玩家选择器显示人数，可拖动滚动条选人。
- `K` 页点搜索框旁的 × 清空搜索，保留其它筛选。支持用 `xijiaomanyan` 搜索「细嚼慢咽」。
- `X` 打开时会替换因「回放」或神话被抢而失效的选项。补位会避开后续待选组，遵守「蔚蓝」「精选」限制。没有足够替补时保留可选项，整组为空时提示并跳到下一组。已排队的特质占用剩余名额。
- 重置后自动关闭之前的选择菜单，同步待选次数。过期面板的选择和刷新不会扣次数。获得新机会时播放提示音，重新连接和同步次数时保持安静。
- `K` 中可输入 `lswk` 搜索「连锁挖矿」。筛选「主动使用」会显示能在 V 列表点击的词条类型，包括「共鸣」。筛选「可净化」会列出带有可净化负面效果的词条。两种筛选都包括尚未收集的词条。
- 默认键位已适配 26.3。保留玩家已有绑定。若沿用了旧版小键盘键位，可在按键设置里重置这三项。界面提示会跟随重新绑定的按键。
- 打开 `V` 后每 10 个游戏刻检查变化，保留当前玩家和滚动位置。个人页显示「天启日」的剩余掉落次数、「猎杀印记」的目标与加速状态、「有福同享」的范围内队友数，以及「精选」「转移」「升华」「净化」的当前条件。可查看技能冷却、周期补给、顺风而行和矿脉嗅觉的流派加成、装备与环境条件、净化状态。共鸣双方都能查看队友和当前共享生命。断开时按各自生命上限比例分配剩余生命。
- 顺手牵羊和远程传输在提交时复核所选物品的种类、数量与组件。如果物品已改变，请重新选择，不扣次数。传送时钟传送失败不扣时钟，也不开始冷却。
- 上局回顾的「词条统计」按玩家汇总。使用次数按贮藏次数实际扣除统计，包含被反制的使用。触发次数按已接入的明确事件统计，例如冲刺、二段跳、周期补给、反制、复活与共鸣建立。常驻属性不逐秒累计，初始物资不算周期补给。连锁挖矿、八十和一键伐木按实际破坏额外方块的操作计次，每次操作最多记一次。幸运矿工按成功掉奖计次，双倍奖品仍算一次。天启日按实际消耗的强制掉落次数统计。旧回顾不会补算历史事件。

### 一局中怎样获得奖励

- **开局时**，每位在线玩家先从尚未拥有的特质中任选一项，再选一次普通词条。
- **拿格时**，每位在线队员各获得一次普通选择，候选独立抽取。你已拥有的词条和其他待选组里的词条不会重复出现。候选不足三个时，界面显示剩余可选项。
- **连线**按棋盘上的横线、竖线和对角线计算，格数胜利模式也生效。拿下一格同时完成两条线时，每位在线队员会得到一次普通选择和两次特质选择，受剩余词条和特质数量限制。
- **结算后**，点击大厅「开始游戏」按钮的下半部分打开「上局回顾」，可查词条选取、首次完成排名、完成时间线和词条统计。选择「继续游戏」会保留已选词条和待选机会，并接着记录本局回顾。

## 词条与特质

### 七个流派

| 流派 | 数量 | 玩法示例 |
| --- | ---: | --- |
| 疾风 | 20 | 「轻装疾行」提升移速，「二段跳」让你在空中再跳一次。 |
| 深掘 | 17 | 「连锁挖矿」一起挖掉相连的同种矿石，「地下视野」方便探索矿洞。 |
| 丰饶 | 24 | 「一键伐木」加快采集，「渔者之幸」为钓鱼提供钓饵 III 和海之眷顾 III。 |
| 猎杀 | 22 | 「趁热打铁」让铁傀儡每次受到你的近战或弹射物伤害时，额外掉落 1 个铁锭。致命一击也生效。 |
| 秘藏 | 15 | 「补给线」定时发放物资，「回村的诱惑」帮助寻找村庄。 |
| 匠造 | 23 | 「便携工作台」方便合成，「随身仓库」让你手持潜影盒或末影箱直接打开。 |
| 唤法 | 20 | 「驯龙高手」让你骑乘生物，「远程传输」可以给队友送物品。 |

流派之间可以自由搭配，同流派也有额外收益。例如「顺风而行」基础增加 18% 移速，每个其他疾风词条再加 3%。已有「轻装疾行」和「二段跳」时，「顺风而行」自身的加成就达到 24%。

### 品质与抽取

普通三选一先按权重抽取品质，再从该品质的可用词条中随机选取。下表为六档品质都可选时的单个候选基础概率。品质池耗尽、特质保底和刷新都会影响最终看到的组合。

| 品质 | 颜色 | 词条数 | 权重 | 基础概率 |
| --- | --- | ---: | ---: | ---: |
| 粗糙 | 绿 | 28 | 200 | 13.33% |
| 普通 | 蓝 | 56 | 720 | 48.00% |
| 稀有 | 紫 | 32 | 465 | 31.00% |
| 传说 | 金 | 21 | 92 | 6.13% |
| 禁忌 | 红 | 3 | 20 | 1.33% |
| 神话 | 彩虹 | 1 | 3 | 0.20% |

唯一的神话词条「创造闪光」每局只允许一名玩家拥有。被其他玩家抢先选走时，系统会尝试替换你候选中的这一项。灰色特质通过独立的特质选择获得。

### 13 个灰色特质

| 特质 | 效果 |
| --- | --- |
| 专精 | 选定一个流派，每次普通三选一至少出现一个该流派词条。已有的待选组也会尝试补上。 |
| 专研 | 每选取 3 个指定流派的词条，下一次普通选择保底出现该流派的紫色或金色词条。 |
| 屏蔽 | 指定一个流派，从之后的候选中排除该流派，并尝试重抽受影响的待选组。 |
| 刷新 | 获得 5 次刷新机会，在三选一界面重新抽取当前候选。 |
| 精选 | 下一次普通选择从金色、红色词条中抽取。 |
| 蔚蓝 | 额外获得一次全蓝色候选的选择机会。 |
| 天赐 | 直接随机获得两个不重复的词条。 |
| 升华 | 选择自己拥有的一个蓝色词条，换成随机紫色词条。 |
| 净化 | 选择一个可净化的已拥有词条，消除其负面效果。 |
| 再蓄 | 补满当前已拥有的非特质贮藏词条的使用次数。 |
| 转移 | 在 `V` 界面将两次词条选择机会交给一名队友，按队友的词池重新抽取。 |
| 反制 | 当其他玩家对你施加可反制的负面词条效果时，自动抵消一次。 |
| 回放 | 获得本局其他玩家对你施加过且已记录的词条，跳过已拥有的词条、特质和神话。 |

保底受可用词池限制。比如同时选择「专精」和「屏蔽」并指定同一流派时，屏蔽优先。「精选」与「专研」同时生效时，只有指定流派的金色词条能同时满足两项要求。

## 管理员指令

以下命令需要游戏管理员权限。`[ ]` 内为可选参数，`< >` 内为必填参数。涉及“自己”的命令以执行命令的玩家为目标。

| 指令 | 用途 |
| --- | --- |
| `/randomperks status` | 查看本局和下局的开关、可用词条数、各玩家已拥有的词条与待选机会。 |
| `/randomperks enable` | 下一局启用随机词条。 |
| `/randomperks disable` | 下一局禁用随机词条。 |
| `/randomperks grant [次数]` | 给自己发放普通选择机会，默认 1 次，可填 1～20。 |
| `/randomperks trait [次数]` | 给自己发放特质选择机会，默认 1 次，可填 1～20。 |
| `/randomperks perk list` | 列出当前可用的词条 ID。 |
| `/randomperks perk add <玩家> <词条ID>` | 给玩家添加一个词条并触发获得效果，ID 支持 Tab 补全。 |
| `/randomperks perk remove <玩家> <词条ID>` | 移除玩家的指定词条并清理对应效果。 |
| `/randomperks perk clear <玩家>` | 清空玩家已拥有的词条，保留待选机会。 |
| `/randomperks simulate` | 为自己模拟一次拿格奖励，触发相关词条效果。 |
| `/randomperks pick <索引>` | 直接选择队首普通候选，索引从 0 开始，可填 0、1、2。 |
| `/randomperks stats [数量]` | 分列普通词条和特质的选取率，每组默认显示 20 项，可填 1～100。 |
| `/randomperks stats low [数量]` | 按选取率从低到高列出展示至少 10 次的候选，数量范围同上。 |
| `/randomperks stats reset` | 清空累计统计并开始新一轮统计。 |

例如，用 `/randomperks perk add @s swift_double_jump` 给自己添加「二段跳」，再用 `/randomperks perk remove @s swift_double_jump` 移除。也可以在控制台执行 `/execute as <玩家> run randomperks grant 1`。

### 配置与存档

| 位置 | 内容 |
| --- | --- |
| `config/random-perks-bingo.json` | 随机词条开关，默认启用。大厅开关和启用、禁用命令都会写入此文件。 |
| `config/random-perks-bingo-stats.json` | 跨局选取率统计。`current` 记录新统计，`legacy` 保留升级前的旧数据（如有）。 |
| `config/random-perks-bingo-recap.json` | 最近一次结算的回顾。 |
| `<世界目录>/random-perks-bingo-recap-active.json` | 当前对局的回顾进度。 |
| `<世界目录>/random-perks-bingo-perks.nbt` | 玩家已拥有的词条、待选队列、使用次数和冷却等对局状态。 |

选取率按「选中次数 ÷ 展示次数」计算。服务端成功下发最终候选后记一次展示，重新打开同一组不会重复计数，单格替换只计新增项。

进行中的词条状态和回顾每 600 tick（正常约 30 秒）保存一次，正常关服时也会保存。

0.1.9 存档记录对局 ID，支持迁移 0.1.8 的旧格式。旧格式没有对局 ID，升级前请保留世界备份，避免混用不同世界或对局的文件。再次保存时保留上一份有效存档 `random-perks-bingo-perks.nbt.bak`。主文件损坏时会尝试读取同局备份，并把损坏文件保存在带 `.rejected-` 的路径。若局号不符、版本不兼容，或损坏且没有可用备份，将记录错误并暂停本局词条存档写入。

## 构建与测试

当前分支使用 **JDK 25** 和 Kotlin 2.3.21。仓库自带 Gradle Wrapper。将 `JAVA_HOME` 指向 JDK 25，首次构建需要联网下载依赖。

**Windows PowerShell**

```powershell
.\gradlew.bat build
```

**Linux / macOS**

```bash
./gradlew build
```

可安装的文件位于 `build/libs/random-perks-bingo-0.1.9.jar`。带 `-sources.jar` 后缀的文件是源码包。

| Gradle 任务 | 用途 |
| --- | --- |
| `test` | 运行自动化测试，报告位于 `build/reports/tests/test/index.html`。 |
| `build` | 编译公共端和客户端代码，运行测试并打包。 |
| `runClient` | 启动开发客户端，默认离线用户名为 `Player839`。 |
| `runServer` | 启动开发服务端，加载当前分支配置的 Bingo。 |

自动化测试覆盖候选补位、过期菜单、待选次数同步、列表增量更新、拼音检索、抽取与保底、连线奖励、目标校验、统计、回顾存取、存档迁移与异常恢复、多人分页和界面布局。验证登录版本校验、多人对局及具体词条的游戏内效果时，还需使用匹配的客户端和服务端进行联机测试。[测试源码](src/test/java/com/randomperks)

## 技术结构

| 模块 | 代码入口 |
| --- | --- |
| 词条注册、效果及抽取 | [注册入口](src/main/java/com/randomperks/perk/content/PerkContent.kt) · [词条定义](src/main/java/com/randomperks/perk/content) · [抽取规则](src/main/java/com/randomperks/roll) |
| Bingo 计分与生命周期 | [计分注入](src/main/java/com/randomperks/mixin/ScoreUpdateServiceMixin.java) · [连线计数](src/main/java/com/randomperks/hook) · [开局与续局](src/main/java/com/randomperks/lifecycle/BingoLifecycle.kt) |
| 对局状态、统计与回顾 | [玩家状态](src/main/java/com/randomperks/state) · [统计](src/main/java/com/randomperks/stats) · [回顾](src/main/java/com/randomperks/recap) |
| 客户端与联机 | [按键](src/client/java/com/randomperks/client/Keybinds.kt) · [界面](src/client/java/com/randomperks/client/screen) · [网络消息](src/main/java/com/randomperks/network) |
| 本地化 | [简体中文](src/main/resources/assets/random-perks-bingo/lang/zh_cn.json) · [English](src/main/resources/assets/random-perks-bingo/lang/en_us.json) |
| 构建与发布 | [依赖版本](gradle.properties) · [运行要求](src/main/resources/fabric.mod.json) · [构建配置](build.gradle) · [GitHub Actions](.github/workflows/build.yml) |

Bingo 的部分内部类型通过 Kotlin `-Xfriend-paths` 在编译时访问。开发运行环境通过 `localRuntime` 加载 Bingo 及其数据库依赖，发布的扩展 JAR 需要配合独立安装的 Bingo 使用。

## 开源协议

[GNU Lesser General Public License v3.0](LICENSE)（`LGPL-3.0-only`）。
