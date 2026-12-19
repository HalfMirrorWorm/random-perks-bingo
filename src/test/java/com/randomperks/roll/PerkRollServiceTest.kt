package com.randomperks.roll

import com.randomperks.game.PerkHighRarityOffer
import com.randomperks.game.PerkOfferService
import com.randomperks.game.PerkOfferService.Repair
import com.randomperks.game.PerkGrantService
import com.randomperks.perk.content.TraitPerks
import com.randomperks.game.PerkStreakBonus
import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkDefinition
import com.randomperks.perk.PerkRegistry
import com.randomperks.perk.PerkRarity
import com.randomperks.state.ChoiceKind
import com.randomperks.state.OfferKind
import com.randomperks.state.PerkStateManager
import com.randomperks.state.PlayerPerkState
import net.minecraft.world.item.ItemStack
import java.util.UUID
import kotlin.random.Random
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 抽取逻辑的纯逻辑单元测试 (不触碰 MC 运行时)。
 */
class PerkRollServiceTest {

    /** 测试用哑元词条 —— icon() 不应被这些测试调用 */
    private abstract class DummyPerk(
        override val id: String,
        override val rarity: PerkRarity,
        override val archetype: PerkArchetype,
    ) : PerkDefinition {
        override fun icon(): ItemStack = throw UnsupportedOperationException("not used in tests")
    }

    private object BlueA : DummyPerk("blue_a", PerkRarity.BLUE, PerkArchetype.SWIFT)
    private object BlueB : DummyPerk("blue_b", PerkRarity.BLUE, PerkArchetype.DELVER)
    private object BlueC : DummyPerk("blue_c", PerkRarity.BLUE, PerkArchetype.HARVEST)
    private object BlueD : DummyPerk("blue_d", PerkRarity.BLUE, PerkArchetype.HUNTER)
    private object PurpleA : DummyPerk("purple_a", PerkRarity.PURPLE, PerkArchetype.SEEKER)
    private object GoldA : DummyPerk("gold_a", PerkRarity.GOLD, PerkArchetype.ARTISAN)
    private object SwiftGold : DummyPerk("swift_gold", PerkRarity.GOLD, PerkArchetype.SWIFT)
    private object SwiftMythic : DummyPerk("swift_mythic", PerkRarity.MYTHIC, PerkArchetype.SWIFT)

    private val allPerks = listOf(BlueA, BlueB, BlueC, BlueD, PurpleA, GoldA)

    @BeforeTest
    fun setup() {
        PerkRegistry.clear()
        allPerks.forEach { PerkRegistry.register(it) }
    }

    private fun newState() = PlayerPerkState(UUID.randomUUID())

    private fun PlayerPerkState.enqueue(vararg options: PerkDefinition, kind: OfferKind = OfferKind.NORMAL) {
        pendingOffers.add(options.map { it.id })
        pendingOfferKinds.add(kind)
        pendingOrder.add(ChoiceKind.PERK)
    }

    @Test
    fun `opening specialization repairs the pre-rolled offer without replacing the other two slots`() {
        val state = newState()
        val original = listOf(BlueB.id, BlueC.id, BlueD.id)
        state.pendingOrder.add(ChoiceKind.TRAIT)
        state.enqueue(BlueB, BlueC, BlueD)
        state.consumeTraitChoice()

        PerkRollBias.set(state, PerkArchetype.SWIFT)

        val adjusted = state.currentOffer()!!
        assertEquals(1, adjusted.count { it == BlueA.id })
        assertEquals(2, original.indices.count { original[it] == adjusted[it] })
        assertEquals(1, state.totalPending)
    }

    @Test
    fun `specialization updates all queued normal offers without changing mixed choice order`() {
        PerkRegistry.register(SwiftGold)
        val state = newState()
        state.enqueue(BlueB, PurpleA)
        state.pendingOrder.add(ChoiceKind.TRAIT)
        state.enqueue(BlueC, kind = OfferKind.BLUE)
        state.enqueue(BlueD, GoldA)
        val order = state.pendingOrder.toList()
        val kinds = state.pendingOfferKinds.toList()

        PerkRollBias.set(state, PerkArchetype.SWIFT)

        assertEquals(order, state.pendingOrder)
        assertEquals(kinds, state.pendingOfferKinds)
        assertEquals(listOf(BlueC.id), state.pendingOffers[1])
        for (index in listOf(0, 2)) {
            assertEquals(2, state.pendingOffers[index].size)
            assertEquals(1, state.pendingOffers[index].count { PerkRegistry.byId(it)?.archetype == PerkArchetype.SWIFT })
        }
        assertEquals(5, state.pendingOffers.flatten().distinct().size)
    }

    @Test
    fun `unchanged offers keep their slots and later offers reserve their own matching perks`() {
        val state = newState()
        state.enqueue(BlueB, PurpleA)
        state.enqueue(BlueC, BlueA, GoldA)
        val originals = state.pendingOffers.toList()

        PerkRollBias.set(state, PerkArchetype.SWIFT)

        assertEquals(originals, state.pendingOffers)
    }

    @Test
    fun `blocked owned or globally taken specialization cannot displace a queued option`() {
        PerkRegistry.register(SwiftMythic)
        val state = newState()
        state.enqueue(BlueB, BlueC)
        PerkExclusion.set(state, PerkArchetype.SWIFT)
        PerkRollBias.set(state, PerkArchetype.SWIFT)
        assertEquals(listOf(BlueB.id, BlueC.id), state.currentOffer())

        PerkExclusion.clear(state)
        state.ownedPerks.add(BlueA)
        val other = PerkStateManager.getOrCreate(UUID.randomUUID())
        try {
            other.ownedPerks.add(SwiftMythic)
            PerkRollBias.set(state, PerkArchetype.SWIFT)
            assertEquals(listOf(BlueB.id, BlueC.id), state.currentOffer())
        } finally {
            PerkStateManager.forget(other.uuid)
        }
    }

    @Test
    fun `old saved offers are repaired once and stay stable when reopened`() {
        PerkRegistry.register(SwiftGold)
        val state = newState()
        state.memory[PerkRollBias.KEY] = PerkArchetype.SWIFT.name
        state.pendingOffers.add(listOf(BlueB.id, BlueC.id))
        state.pendingOrder.add(ChoiceKind.PERK)
        PerkRollBias.ensureSpecialization(state, 0)
        val adjusted = state.currentOffer()!!.toList()
        assertEquals(1, adjusted.count { PerkRegistry.byId(it)?.archetype == PerkArchetype.SWIFT })
        repeat(10) { PerkRollBias.ensureSpecialization(state, 0) }
        assertEquals(adjusted, state.currentOffer())
    }

    @Test
    fun `pending high roll can still use the last gold perk after a blue offer`() {
        val state = newState()
        state.enqueue(BlueB, kind = OfferKind.BLUE)
        state.enqueue(BlueC, BlueD)
        PerkHighRarityOffer.markNext(state)

        PerkRollBias.set(state, PerkArchetype.ARTISAN)

        assertEquals(listOf(BlueB.id), state.currentOffer())
        state.consumeOffer()
        assertTrue(PerkHighRarityOffer.isNextPending(state))
        assertEquals(listOf(GoldA.id), PerkHighRarityOffer.roll(state).map { it.id })
    }

    @Test
    fun `specialization never displaces the only available streak slot`() {
        val state = newState()
        state.enqueue(PurpleA)
        PerkStreakBonus.setArchetype(state, PerkArchetype.SEEKER)
        state.memory["streak_current"] = "1"

        PerkRollBias.set(state, PerkArchetype.SWIFT)

        assertEquals(listOf(PurpleA.id), state.currentOffer())
        assertTrue(PerkStreakBonus.isCurrent(state))
    }

    @Test
    fun `current high rarity and streak guarantees survive specialization`() {
        val hunterRed = object : DummyPerk("hunter_red", PerkRarity.RED, PerkArchetype.HUNTER) {}
        PerkRegistry.register(hunterRed)
        val state = newState()
        state.enqueue(GoldA, hunterRed)
        PerkHighRarityOffer.markCurrent(state)
        PerkStreakBonus.setArchetype(state, PerkArchetype.ARTISAN)
        state.memory["streak_current"] = "1"

        PerkRollBias.set(state, PerkArchetype.SWIFT)
        assertEquals(listOf(GoldA.id, hunterRed.id), state.currentOffer())
        PerkRegistry.register(SwiftGold)
        PerkRollBias.ensureSpecialization(state, 0)
        assertEquals(listOf(GoldA.id, SwiftGold.id), state.currentOffer())
        assertTrue(PerkStreakBonus.isCurrent(state))
        assertTrue(PerkHighRarityOffer.isCurrentHigh(state))
    }

    @Test
    fun `returns exactly 3 distinct options when pool is large enough`() {
        val options = PerkRollService.rollOptions(newState(), 3)
        assertEquals(3, options.size)
        assertEquals(3, options.map { it.id }.toSet().size, "options must be distinct")
    }

    @Test
    fun `excludes owned perks`() {
        val state = newState()
        state.ownedPerks.add(BlueA)
        state.ownedPerks.add(PurpleA)

        repeat(50) {
            val options = PerkRollService.rollOptions(state, 3, Random(it))
            assertTrue(options.none { it.id == BlueA.id || it.id == PurpleA.id })
        }
    }

    @Test
    fun `specialization guarantees at least one perk of the chosen archetype`() {
        val state = newState()
        PerkRollBias.set(state, PerkArchetype.SWIFT)

        repeat(200) { seed ->
            val options = PerkRollService.rollOptions(state, 3, Random(seed))
            assertEquals(3, options.size)
            assertTrue(
                options.any { it.archetype == PerkArchetype.SWIFT },
                "seed=$seed options=${options.map { it.id }}",
            )
        }
    }

    @Test
    fun `specialization skips the guarantee when the archetype pool is exhausted`() {
        val state = newState()
        state.ownedPerks.add(BlueA) // 池子里唯一的 SWIFT 词条
        PerkRollBias.set(state, PerkArchetype.SWIFT)

        val options = PerkRollService.rollOptions(state, 3, Random(1))
        assertEquals(3, options.size)
        assertTrue(options.none { it.archetype == PerkArchetype.SWIFT })
    }

    @Test
    fun `blue roll only returns blue perks`() {
        val state = newState()
        repeat(100) { seed ->
            val options = PerkRollService.rollBlueOptions(state, 3, Random(seed))
            assertEquals(3, options.size)
            assertTrue(
                options.all { it.rarity == PerkRarity.BLUE },
                "seed=$seed options=${options.map { it.id }}",
            )
        }
    }

    @Test
    fun `blue roll excludes owned and pending blue perks`() {
        val state = newState()
        state.ownedPerks.add(BlueA)
        state.pendingOffers.add(listOf(BlueB.id))

        val options = PerkRollService.rollBlueOptions(state, 3, Random(1))
        assertEquals(setOf(BlueC.id, BlueD.id), options.map { it.id }.toSet())
    }

    @Test
    fun `blue roll keeps specialization guarantee inside the blue pool`() {
        val state = newState()
        PerkRollBias.set(state, PerkArchetype.SWIFT) // 蓝色池里唯一的 SWIFT 词条是 BlueA

        repeat(100) { seed ->
            val options = PerkRollService.rollBlueOptions(state, 3, Random(seed))
            assertTrue(
                options.any { it.id == BlueA.id },
                "seed=$seed options=${options.map { it.id }}",
            )
        }
    }

    @Test
    fun `removeLastPerkChoices removes the newest normal choices and keeps trait order`() {
        val state = newState()
        state.pendingOffers.add(listOf("a"))
        state.pendingOfferKinds.add(OfferKind.NORMAL)
        state.pendingOrder.add(ChoiceKind.PERK)
        state.pendingOrder.add(ChoiceKind.TRAIT)
        state.pendingOffers.add(listOf("b"))
        state.pendingOfferKinds.add(OfferKind.BLUE)
        state.pendingOrder.add(ChoiceKind.PERK)
        state.pendingOffers.add(listOf("c"))
        state.pendingOfferKinds.add(OfferKind.NORMAL)
        state.pendingOrder.add(ChoiceKind.PERK)

        assertTrue(state.removeLastPerkChoices(2))
        assertEquals(listOf(ChoiceKind.PERK, ChoiceKind.TRAIT), state.pendingOrder)
        assertEquals(listOf(listOf("a")), state.pendingOffers)
        assertEquals(listOf(OfferKind.NORMAL), state.pendingOfferKinds)
        assertEquals(listOf("a"), state.currentOffer())
    }

    @Test
    fun `removeLastPerkChoices refuses when there are not enough normal choices`() {
        val state = newState()
        state.pendingOffers.add(listOf("a"))
        state.pendingOfferKinds.add(OfferKind.NORMAL)
        state.pendingOrder.add(ChoiceKind.PERK)
        state.pendingOrder.add(ChoiceKind.TRAIT)

        assertTrue(!state.removeLastPerkChoices(2))
        assertEquals(1, state.pendingOffers.size)
        assertEquals(2, state.pendingOrder.size)
    }

    @Test
    fun `degrades gracefully when pool is smaller than requested`() {
        val state = newState()
        // 只留 2 个可用
        allPerks.drop(2).forEach { state.ownedPerks.add(it) }

        val options = PerkRollService.rollOptions(state, 3, Random(1))
        assertEquals(2, options.size)
    }

    @Test
    fun `returns empty when pool is exhausted`() {
        val state = newState()
        allPerks.forEach { state.ownedPerks.add(it) }

        val options = PerkRollService.rollOptions(state, 3)
        assertTrue(options.isEmpty())
    }

    @Test
    fun `rarity distribution roughly follows configured weights`() {
        val random = Random(42)
        val samples = 60_000
        val counts = mutableMapOf<PerkRarity, Int>()
        repeat(samples) {
            val r = PerkRollService.rollRarity(PerkRarity.entries, random)
            counts[r] = (counts[r] ?: 0) + 1
        }

        val total = PerkRarity.entries.sumOf { it.weight }.toDouble()
        for (rarity in PerkRarity.entries) {
            val expected = rarity.weight / total
            val actual = (counts[rarity] ?: 0) / samples.toDouble()
            assertTrue(
                kotlin.math.abs(expected - actual) < 0.02,
                "rarity $rarity expected≈$expected actual=$actual",
            )
        }
    }

    @Test
    fun `players are fully independent - another player owning a perk does not remove it from your pool`() {
        val a = newState()
        val b = newState()

        // A 拥有 BlueA 与 GoldA (含传说词条)
        a.ownedPerks.add(BlueA)
        a.ownedPerks.add(GoldA)

        // B 的候选池与 A 无关: 仍可获得这些词条
        val optionsB = PerkRollService.rollOptions(b, 6, Random(1)).map { it.id }
        assertEquals(6, optionsB.size)
        assertTrue(BlueA.id in optionsB, "perk owned by player A must still be available to player B")
        assertTrue(GoldA.id in optionsB, "gold perk owned by player A must still be available to player B")
    }

    @Test
    fun `subsequent offers never repeat perks already in the queue`() {
        val state = newState()

        // 测试池共 6 个词条 -> 连续发放 2 组 (每组 3 个) 恰好覆盖
        val seen = mutableSetOf<String>()
        repeat(2) { i ->
            val offer = PerkRollService.rollOptions(state, 3, Random(i)).map { it.id }
            assertEquals(3, offer.size)
            for (id in offer) {
                assertTrue(id !in seen, "perk $id already appeared in an earlier pending offer")
            }
            seen.addAll(offer)
            state.pendingOffers.add(offer)
            state.pendingOrder.add(ChoiceKind.PERK)
        }

        // 池子已被队列耗尽 -> 无法再发放
        assertTrue(PerkRollService.rollOptions(state, 3, Random(2)).isEmpty())
    }

    @Test
    fun `owned perk state resets fully`() {
        val state = newState()
        state.ownedPerks.add(BlueA)
        state.pendingOffers.add(listOf("blue_a", "blue_b", "blue_c"))
        state.pendingOrder.add(ChoiceKind.PERK)
        state.cooldowns["x"] = 1L

        state.reset()

        assertEquals(0, state.pendingChoices)
        assertTrue(state.ownedPerks.isEmpty())
        assertTrue(state.cooldowns.isEmpty())
        assertEquals(null, state.currentOffer())
    }

    @Test
    fun `consuming an offer keeps the remaining queue in order`() {
        val state = newState()
        state.pendingOffers.add(listOf("a"))
        state.pendingOrder.add(ChoiceKind.PERK)
        state.pendingOffers.add(listOf("b"))
        state.pendingOrder.add(ChoiceKind.PERK)

        assertEquals(2, state.pendingChoices)
        assertEquals(listOf("a"), state.currentOffer())

        state.consumeOffer()
        assertEquals(1, state.pendingChoices)
        assertEquals(listOf("b"), state.currentOffer())
    }

    @Test
    fun `each player rolls independently`() {
        val a = newState()
        val b = newState()
        a.ownedPerks.add(BlueA)

        // A 的候选不应包含自己已有的; B 的候选不受 A 影响
        repeat(30) {
            val optionsA = PerkRollService.rollOptions(a, 3, Random(it))
            assertTrue(optionsA.none { it.id == BlueA.id })
        }
        val optionsB = PerkRollService.rollOptions(b, 3, Random(1))
        assertEquals(3, optionsB.size)
    }

    @Test fun `replay acquiring all three options leaves a fresh playable offer`() {
        val state = newState()
        state.enqueue(BlueA, BlueB, BlueC)
        state.ownedPerks.addAll(listOf(BlueA, BlueB, BlueC))
        assertEquals(Repair.REPLACED, PerkOfferService.repairHead(state))
        assertEquals(setOf(BlueD.id, PurpleA.id, GoldA.id), state.currentOffer()!!.toSet())
        val repaired = state.currentOffer()
        assertEquals(Repair.UNCHANGED, PerkOfferService.repairHead(state))
        assertEquals(repaired, state.currentOffer())
        assertEquals(1, state.pendingChoices)
    }

    @Test fun `a taken mythic cannot be replaced by a reserved offer`() {
        PerkRegistry.register(SwiftMythic)
        val owner = PerkStateManager.getOrCreate(UUID.randomUUID())
        try {
            owner.ownedPerks.add(SwiftMythic)
            val state = newState()
            state.enqueue(BlueA, SwiftMythic, BlueB)
            state.enqueue(BlueC, BlueD, PurpleA)
            val token = state.openMenu(ChoiceKind.PERK, state.currentOffer()!!)
            assertEquals(Repair.REPLACED, PerkOfferService.repairHead(state))
            assertEquals(listOf(BlueA.id, GoldA.id, BlueB.id), state.currentOffer())
            assertEquals(listOf(BlueC.id, BlueD.id, PurpleA.id), state.pendingOffers.last())
            assertTrue(!state.accepts(token, ChoiceKind.PERK, BlueA.id))
        } finally {
            PerkStateManager.forget(owner.uuid)
        }
    }

    @Test fun `empty pool removes only invalid cards and never reports a replacement`() {
        val state = newState()
        state.enqueue(BlueA, BlueB, BlueC)
        state.enqueue(BlueD, PurpleA, GoldA)
        state.ownedPerks.addAll(listOf(BlueA, BlueB))
        assertEquals(Repair.REDUCED, PerkOfferService.repairHead(state))
        assertEquals(listOf(BlueC.id), state.currentOffer())
        state.ownedPerks.add(BlueC)
        assertEquals(Repair.EMPTY, PerkOfferService.repairHead(state))
        state.consumeOffer()
        assertEquals(Repair.UNCHANGED, PerkOfferService.repairHead(state))
        assertEquals(1, state.pendingChoices)
    }

    @Test fun `repair respects blue high and exclusion filters`() {
        val state = newState()
        state.enqueue(BlueA, BlueB, BlueC, kind = OfferKind.BLUE)
        PerkExclusion.set(state, PerkArchetype.SWIFT)
        assertEquals(Repair.REPLACED, PerkOfferService.repairHead(state))
        assertEquals(listOf(BlueD.id, BlueB.id, BlueC.id), state.currentOffer())
        state.consumeOffer()
        state.enqueue(BlueB)
        PerkHighRarityOffer.markCurrent(state)
        assertEquals(Repair.REPLACED, PerkOfferService.repairHead(state))
        assertEquals(listOf(GoldA.id), state.currentOffer())
    }

    @Test fun `trait capacity subtracts only queued traits`() {
        val state = newState()
        state.ownedPerks.addAll(TraitPerks.ALL.dropLast(1))
        state.enqueue(BlueA)
        assertEquals(1, PerkGrantService.freeTraits(state))
        state.pendingOrder.add(ChoiceKind.TRAIT)
        assertEquals(0, PerkGrantService.freeTraits(state))
        state.pendingOrder.add(ChoiceKind.TRAIT)
        assertEquals(0, PerkGrantService.freeTraits(state))
    }

    @Test fun `reset forgets historical players but pending only states survive saves`() {
        val state = PerkStateManager.getOrCreate(UUID.randomUUID())
        assertTrue(!state.hasSavedData())
        state.pendingOrder.add(ChoiceKind.TRAIT)
        assertTrue(state.hasSavedData())
        state.consumeTraitChoice()
        assertTrue(!state.hasSavedData())
        state.memory["applied_perks"] = "summon_swap"
        assertTrue(state.hasSavedData())
        PerkStateManager.resetAll()
        assertTrue(!state.hasSavedData())
        assertTrue(PerkStateManager.all().isEmpty())
    }

    @Test fun `refresh and reopen keep the last specialization or streak candidate`() {
        for (streak in listOf(false, true)) {
            val state = newState()
            state.enqueue(PurpleA, BlueB, BlueC)
            if (streak) {
                state.ownedPerks.add(TraitPerks.ArchetypeStreak)
                PerkStreakBonus.setArchetype(state, PurpleA.archetype)
                state.memory["streak_current"] = "1"
            } else PerkRollBias.set(state, PurpleA.archetype)
            assertTrue(com.randomperks.game.PerkRefreshService.replaceHead(state))
            val fresh = state.currentOffer()!!
            assertTrue(PurpleA.id in fresh)
            repeat(5) {
                PerkOfferService.applyGuarantees(state)
                assertEquals(fresh, state.currentOffer())
            }
        }
    }

    @Test fun `exhaustion leaves high roll current without consuming a refresh`() {
        val state = newState()
        state.enqueue(GoldA)
        state.enqueue(BlueA, BlueB, BlueC)
        state.enqueue(BlueD, PurpleA)
        PerkHighRarityOffer.markCurrent(state)
        assertTrue(!com.randomperks.game.PerkRefreshService.replaceHead(state))
        assertTrue(PerkHighRarityOffer.isCurrentHigh(state))
        assertEquals(listOf(GoldA.id), state.currentOffer())
    }

    @Test fun `public cards reused until a charge changes and personal roster ignores charge changes`() {
        val state = newState()
        state.ownedPerks.add(TraitPerks.ChoiceTransfer)
        val other = state.cardSnapshot(1, false)
        val own = state.cardSnapshot(1, true)
        assertTrue(other === state.cardSnapshot(2, false))
        state.usedPerks.add(TraitPerks.ChoiceTransfer.id)
        assertEquals(0, state.cardSnapshot(3, false).single().second)
        assertTrue(own === state.cardSnapshot(3, true))
        state.reset()
        assertTrue(state.cardSnapshot(3, false).isEmpty())
    }
}
