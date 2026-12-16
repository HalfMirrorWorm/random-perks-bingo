package com.randomperks.command

import com.randomperks.config.PerkConfig
import com.randomperks.game.PerkGrantService
import com.randomperks.game.PerkOfferService
import com.randomperks.game.PerkSession
import com.randomperks.game.RewindService
import com.randomperks.perk.PerkContext
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.content.MythicPerks
import com.randomperks.state.PerkStateManager
import com.randomperks.stats.PerkStatsService
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.SuggestionProvider
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.minecraft.commands.arguments.EntityArgument
import net.minecraft.commands.Commands
import net.minecraft.commands.Commands.argument
import net.minecraft.commands.Commands.literal
import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.Component

/**
 * 开发者/调试命令: /randomperks
 *
 * - status   查看词条注册与玩家状态概况
 * - grant [n]  给自己发放 n 次选择机会 (默认 1)
 * - trait [n]  给自己发放 n 次特质选择机会 (默认 1)
 * - simulate   模拟"本队完成一个格子"的完整触发链路
 */
object RandomPerksCommands {

    /** 默认展示多少条统计 */
    private const val DEFAULT_STATS_LIMIT = 20

    fun register() {
        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ ->
            dispatcher.register(
                literal("randomperks")
                    .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                    .then(
                        literal("status").executes { ctx ->
                            val states = PerkStateManager.all()
                            val owned = states.sumOf { it.ownedPerks.size }
                            val pending = states.sumOf { it.totalPending }
                            ctx.source.sendSuccess({
                                Component.literal(
                                    "[RandomPerks] 本局=${if (PerkSession.isEnabled()) "启用" else "禁用"}, " +
                                        "下局=${if (PerkConfig.enabled) "启用" else "禁用"}, " +
                                        "perks=${PerkRegistry.size()}, players=${states.size}, owned=$owned, pending=$pending"
                                )
                            }, false)
                            states.forEach { s ->
                                ctx.source.sendSuccess({
                                    Component.literal(
                                        "  ${s.uuid}: owned=${s.ownedPerks.joinToString { it.id }}, " +
                                            "pending=${s.totalPending} (normal=${s.pendingOffers.size}, trait=${s.pendingOrder.count { it == com.randomperks.state.ChoiceKind.TRAIT }}), current=${s.currentOffer()}"
                                    )
                                }, false)
                            }
                            1
                        }
                    )
                    .then(
                        literal("enable").executes { ctx ->
                            PerkConfig.set(true)
                            ctx.source.sendSuccess({
                                Component.literal("[RandomPerks] 词条系统已启用 —— 将于【下一局】生效 (当前对局不受影响)")
                            }, true)
                            1
                        }
                    )
                    .then(
                        literal("disable").executes { ctx ->
                            PerkConfig.set(false)
                            ctx.source.sendSuccess({
                                Component.literal("[RandomPerks] 词条系统已禁用 —— 将于【下一局】生效 (当前对局继续运行)")
                            }, true)
                            1
                        }
                    )
                    .then(
                        literal("grant").executes { ctx -> grantSelf(ctx, 1) }
                            .then(
                                net.minecraft.commands.Commands.argument(
                                    "count",
                                    com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 20),
                                ).executes { ctx ->
                                    grantSelf(ctx, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "count"))
                                }
                            )
                    )
                    .then(
                        literal("trait").executes { ctx -> grantTraitSelf(ctx, 1) }
                            .then(
                                argument("count", IntegerArgumentType.integer(1, 20)).executes { ctx ->
                                    grantTraitSelf(ctx, IntegerArgumentType.getInteger(ctx, "count"))
                                }
                            )
                    )
                    .then(
                        literal("simulate").executes { ctx ->
                            val player = ctx.source.player ?: return@executes 0
                            // 模拟"该玩家所在队伍完成了一个格子"的完整触发链路
                            PerkGrantService.onTeamScored(listOf(player.uuid), "test:simulated_objective")
                            1
                        }
                    )
                    .then(
                        literal("pick").then(
                            net.minecraft.commands.Commands.argument(
                                "index",
                                com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 2),
                            ).executes { ctx ->
                                val player = ctx.source.player ?: return@executes 0
                                val index = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(ctx, "index")
                                // 服务端直接执行"选择" (跳过客户端, 用于自动化测试)
                                val state = PerkStateManager.getOrCreate(player.uuid)
                                ctx.source.sendSuccess({
                                    Component.literal("[RandomPerks] current offer: ${state.currentOffer()}")
                                }, false)
                                PerkOfferService.handlePick(player, index)
                                1
                            }
                        )
                    )
                    .then(
                        literal("stats")
                            .executes { ctx -> printStats(ctx, DEFAULT_STATS_LIMIT, ascending = false) }
                            .then(
                                literal("reset").executes { ctx ->
                                    PerkStatsService.reset()
                                    ctx.source.sendSuccess({
                                        Component.literal("[RandomPerks] 词条选取率统计已清空, 从现在重新累计。")
                                    }, false)
                                    1
                                }
                            )
                            .then(
                                // 最不受欢迎: 只统计样本足够的词条, 用来找"名不副实"的档位
                                literal("low")
                                    .executes { ctx -> printStats(ctx, DEFAULT_STATS_LIMIT, ascending = true) }
                                    .then(
                                        argument("count", IntegerArgumentType.integer(1, 100))
                                            .executes { ctx ->
                                                printStats(
                                                    ctx,
                                                    IntegerArgumentType.getInteger(ctx, "count"),
                                                    ascending = true,
                                                )
                                            }
                                    )
                            )
                            .then(
                                argument("count", IntegerArgumentType.integer(1, 100))
                                    .executes { ctx ->
                                        printStats(
                                            ctx,
                                            IntegerArgumentType.getInteger(ctx, "count"),
                                            ascending = false,
                                        )
                                    }
                            )
                    )
                    .then(
                        literal("perk")
                            .then(
                                literal("list").executes { ctx ->
                                    ctx.source.sendSuccess({
                                        Component.literal("[RandomPerks] ${PerkRegistry.size()} 个词条:")
                                    }, false)
                                    PerkRegistry.all.forEach { perk ->
                                        ctx.source.sendSuccess({
                                            Component.literal("  ${perk.id} (${perk.rarity} · ${perk.archetype.id})")
                                        }, false)
                                    }
                                    1
                                }
                            )
                            .then(
                                literal("add")
                                    .then(
                                        argument("player", EntityArgument.player())
                                            .then(
                                                argument("perkId", StringArgumentType.string())
                                                    .suggests(perkSuggestions)
                                                    .executes { ctx -> addPerk(ctx) }
                                            )
                                    )
                            )
                            .then(
                                literal("remove")
                                    .then(
                                        argument("player", EntityArgument.player())
                                            .then(
                                                argument("perkId", StringArgumentType.string())
                                                    .suggests(perkSuggestions)
                                                    .executes { ctx -> removePerk(ctx) }
                                            )
                                    )
                            )
                            .then(
                                literal("clear")
                                    .then(
                                        argument("player", EntityArgument.player())
                                            .executes { ctx -> clearPerks(ctx) }
                                    )
                            )
                    )
            )
        }
    }

    /**
     * 打印词条选取率报告。
     *
     * 只看"选得多不多"没法判断平衡 —— 同一组候选里的词条稀有度不同, 基准线本来就不一样。
     * 所以报告给三样东西:
     * 1. 各稀有度的整体选取率 (该档 picked/offered), 作为基准;
     * 2. 每个词条相对**自己稀有度基准**的差值 (pt) —— 负得越多, 说明同档位里越不受欢迎;
     * 3. 样本量标记: 展示次数不足 [PerkStatsService.MIN_SAMPLES] 的用 `*` 标出。
     *
     * @param ascending true = 最不受欢迎 (只统计样本足够的词条); false = 最受欢迎
     */
    private fun printStats(ctx: CommandContext<CommandSourceStack>, limit: Int, ascending: Boolean): Int {
        val legacyPicks = PerkStatsService.legacyPicks()
        if (legacyPicks > 0) {
            ctx.source.sendSuccess({
                Component.literal("[RandomPerks] 旧版的 $legacyPicks 次选择已单独保留，因缺少完整展示记录，未计入本期选取率。")
            }, false)
        }
        val all = PerkStatsService.entries()
        if (all.isEmpty()) {
            ctx.source.sendSuccess({ Component.literal("[RandomPerks] 本期还没有候选展示记录。") }, false)
            return 0
        }

        val summaries = PerkStatsService.raritySummaries()
        val sinceText = PerkStatsService.since()?.let { "数据自 $it · " } ?: ""
        ctx.source.sendSuccess({
            Component.literal(
                "[RandomPerks] 词条选取率 · $sinceText" +
                    "累计展示 ${PerkStatsService.totalOffered()} / 选中 ${PerkStatsService.totalPicked()}"
            )
        }, false)

        val (traits, perks) = all.partition { it.rarity == PerkRarity.TRAIT }
        val (traitSummary, perkSummaries) = summaries.partition { it.rarity == PerkRarity.TRAIT }
        val perkCount = printStatsGroup(ctx, "普通词条", perks, perkSummaries, limit, ascending)
        val traitCount = printStatsGroup(ctx, "特质", traits, traitSummary, limit, ascending)
        if (!ascending) {
            ctx.source.sendSuccess({
                Component.literal("  * = 样本不足 (展示 < ${PerkStatsService.MIN_SAMPLES} 次)，仅供参考")
            }, false)
        }
        return perkCount + traitCount
    }

    private fun printStatsGroup(
        ctx: CommandContext<CommandSourceStack>,
        label: String,
        all: List<PerkStatsService.Entry>,
        summaries: List<PerkStatsService.RaritySummary>,
        limit: Int,
        ascending: Boolean,
    ): Int {
        if (all.isEmpty()) return 0
        val offered = all.sumOf { it.offered }
        val picked = all.sumOf { it.picked }
        ctx.source.sendSuccess({
            Component.literal("[RandomPerks] $label · 展示 $offered / 选中 $picked · 选取率 ${percent(picked.toFloat() / offered)}")
        }, false)
        val rarityRates = summaries.associate { it.rarity to it.rate }
        // 稀有度基准 (加权: 该档整体的 picked/offered)
        if (summaries.size > 1) {
            ctx.source.sendSuccess({
                val line = Component.literal("[RandomPerks] 稀有度基准: ")
                summaries.forEachIndexed { index, summary ->
                    if (index > 0) line.append(Component.literal(" · "))
                    line.append(Component.translatable("random-perks-bingo.rarity.${summary.rarity.name.lowercase()}"))
                    line.append(Component.literal(" ${percent(summary.rate)} (n=${summary.offered})"))
                }
                line
            }, false)
        }

        val ranked = if (ascending) {
            // 最不受欢迎只统计样本足够的, 否则 1/1=100% 这种会天天霸榜
            all.filter { it.sufficient }.sortedBy { it.rate }
        } else {
            // 样本足够的排前面, 低样本的沉到末尾 (仍会带 * 标出来)
            all.sortedWith(
                compareByDescending<PerkStatsService.Entry> { it.sufficient }
                    .thenByDescending { it.rate }
                    .thenByDescending { it.offered }
            )
        }
        if (ranked.isEmpty()) {
            ctx.source.sendSuccess({
                Component.literal("[RandomPerks] 本组暂无展示满 ${PerkStatsService.MIN_SAMPLES} 次的候选。")
            }, false)
            return 0
        }

        ctx.source.sendSuccess({
            Component.literal(
                "[RandomPerks] " + (if (ascending) "最不受欢迎" else "最受欢迎") +
                    " —— 前 ${minOf(limit, ranked.size)} 项 (相对同稀有度基准):"
            )
        }, false)

        ranked.take(limit).forEachIndexed { index, entry ->
            val base = entry.rarity?.let { rarityRates[it] }
            val delta = base?.let { entry.rate - it }
            val deltaText = if (delta == null) "" else String.format(java.util.Locale.ROOT, " (%+.1fpt)", delta * 100f)
            val sampleMark = if (entry.sufficient) "" else " *"
            val rarityText = entry.rarity?.let {
                Component.translatable("random-perks-bingo.rarity.${it.name.lowercase()}")
            } ?: Component.literal("?")

            ctx.source.sendSuccess({
                Component.literal("  ${index + 1}. ")
                    .append(Component.translatable("random-perks-bingo.perk.${entry.id}.name"))
                    .append(Component.literal(" (${entry.id} · "))
                    .append(rarityText)
                    .append(
                        Component.literal(
                            ") · 展示 ${entry.offered} / 选中 ${entry.picked} · " +
                                percent(entry.rate) + deltaText + sampleMark
                        )
                    )
            }, false)
        }

        return ranked.size
    }

    private fun percent(value: Float): String =
        String.format(java.util.Locale.ROOT, "%.1f%%", value * 100f)

    private fun grantSelf(ctx: CommandContext<CommandSourceStack>, count: Int): Int {
        val player = ctx.source.player ?: return 0
        PerkGrantService.grantChoice(player, count)
        return count
    }

    private fun grantTraitSelf(ctx: CommandContext<CommandSourceStack>, count: Int): Int {
        val player = ctx.source.player ?: return 0
        val state = PerkStateManager.getOrCreate(player.uuid)
        val before = state.pendingOrder.count { it == com.randomperks.state.ChoiceKind.TRAIT }
        PerkGrantService.grantTraitChoices(listOf(player), count)
        val granted = state.pendingOrder.count { it == com.randomperks.state.ChoiceKind.TRAIT } - before

        if (granted <= 0) {
            ctx.source.sendFailure(Component.literal("[RandomPerks] 没有可获得的特质选择机会 (特质已全部拥有)"))
            return 0
        }
        ctx.source.sendSuccess({
            Component.literal("[RandomPerks] 已发放 $granted 次特质选择机会 (总待选 ${state.totalPending} 次)")
        }, false)
        return granted
    }

    // ---- 词条编辑 (调试) ----

    private val perkSuggestions: SuggestionProvider<CommandSourceStack> =
        SuggestionProvider { _, builder ->
            PerkRegistry.all.forEach { perk ->
                builder.suggest(perk.id, Component.literal("${perk.rarity} · ${perk.archetype.id}"))
            }
            builder.buildFuture()
        }

    private fun addPerk(ctx: CommandContext<CommandSourceStack>): Int {
        val target = EntityArgument.getPlayer(ctx, "player")
        val perkId = StringArgumentType.getString(ctx, "perkId")
        val perk = PerkRegistry.byId(perkId) ?: run {
            ctx.source.sendFailure(Component.literal("未知词条: $perkId (可用 /randomperks perk list 查看)"))
            return 0
        }

        val state = PerkStateManager.getOrCreate(target.uuid)
        if (state.hasPerk(perk.id)) {
            ctx.source.sendFailure(Component.literal("${target.name.string} 已拥有词条 ${perk.id}"))
            return 0
        }

        if (perk === MythicPerks.TimeRewind && !RewindService.canBegin) {
            ctx.source.sendFailure(RewindService.unavailableMessage())
            return 0
        }
        state.ownedPerks.add(perk)
        runCatching { perk.onAcquire(PerkContext(target, state)) }
            .onFailure { ctx.source.sendFailure(Component.literal("应用效果时出错: ${it.message}")) }
        PerkGrantService.notifyPerkListChanged(target)
        PerkGrantService.syncAbilities(target)

        ctx.source.sendSuccess({
            Component.literal("已为 ${target.name.string} 添加词条: ${perk.id} (${perk.rarity})")
        }, true)
        return 1
    }

    private fun removePerk(ctx: CommandContext<CommandSourceStack>): Int {
        val target = EntityArgument.getPlayer(ctx, "player")
        val perkId = StringArgumentType.getString(ctx, "perkId")

        val state = PerkStateManager.getOrCreate(target.uuid)
        val perk = state.ownedPerks.find { it.id == perkId } ?: run {
            ctx.source.sendFailure(Component.literal("${target.name.string} 没有词条 $perkId"))
            return 0
        }

        state.ownedPerks.remove(perk)
        state.usedPerks.remove(perk.id)
        state.useCounts.remove(perk.id)
        runCatching { perk.onRemove(PerkContext(target, state)) }
            .onFailure { ctx.source.sendFailure(Component.literal("清理效果时出错: ${it.message}")) }
        PerkGrantService.notifyPerkListChanged(target)
        PerkGrantService.syncAbilities(target)

        ctx.source.sendSuccess({
            Component.literal("已移除 ${target.name.string} 的词条: ${perk.id}")
        }, true)
        return 1
    }

    private fun clearPerks(ctx: CommandContext<CommandSourceStack>): Int {
        val target = EntityArgument.getPlayer(ctx, "player")
        val state = PerkStateManager.getOrCreate(target.uuid)

        val count = state.ownedPerks.size
        val perks = state.ownedPerks.toList()
        state.ownedPerks.clear()
        state.usedPerks.clear()
        state.useCounts.clear()
        for (perk in perks) {
            runCatching { perk.onRemove(PerkContext(target, state)) }
        }
        PerkGrantService.syncAbilities(target)

        ctx.source.sendSuccess({
            Component.literal("已清空 ${target.name.string} 的 $count 个词条")
        }, true)
        return count
    }
}
