package com.randomperks.game

import com.randomperks.network.AtlasScroll
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.*
import io.netty.buffer.Unpooled
import net.minecraft.core.BlockPos
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes
import net.minecraft.world.level.saveddata.maps.MapItemSavedData
import net.minecraft.world.phys.Vec3
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.*

class ExpeditionTest {
    @BeforeTest fun bootstrap() = TestItemRegistry.load()

    @Test fun `twelve distinct additions leave freezing on the original snowball perk`() {
        val tiers = mapOf(
            PerkRarity.BLUE to listOf(HarvestPerks.Cuttings, HarvestPerks.FruitNinja,
                HunterPerks.Backstab, SeekerPerks.Adventurer, SeekerPerks.RuinSight),
            PerkRarity.PURPLE to listOf(HarvestPerks.Crossbreed, SeekerPerks.TreasureHunter,
                ArtisanPerks.AirSteps, SeekerPerks.Atlas),
            PerkRarity.RED to listOf(ArtisanPerks.Endurance, HunterPerks.Levelism, ArtisanPerks.LifePack),
        )
        assertEquals(12, tiers.values.flatten().map { it.id }.distinct().size)
        for ((tier, perks) in tiers) for (perk in perks) {
            assertEquals(tier, perk.rarity)
            assertFalse(perk.icon().isEmpty)
        }
        assertEquals("summon_big_snowball", HunterPerks.BigSnowball.id)
        assertEquals(40, TemporaryTerrain.FREEZE_TICKS)
    }

    @Test fun `cuttings include mangroves azaleas and the three poplar colors`() {
        assertSame(Items.OAK_SAPLING, GardenService.sapling(Blocks.OAK_LEAVES))
        assertSame(Items.MANGROVE_PROPAGULE, GardenService.sapling(Blocks.MANGROVE_LEAVES))
        assertSame(Items.FLOWERING_AZALEA, GardenService.sapling(Blocks.FLOWERING_AZALEA_LEAVES))
        for (leaves in listOf(Blocks.YELLOW_POPLAR_LEAVES, Blocks.RED_POPLAR_LEAVES, Blocks.ORANGE_POPLAR_LEAVES))
            assertSame(Items.POPLAR_SAPLING, GardenService.sapling(leaves))
        assertNull(GardenService.sapling(Blocks.OAK_LOG))
    }

    @Test fun `fruit reward is pie or glistering slice only`() {
        assertSame(Items.PUMPKIN_PIE, GardenService.fruit(Blocks.PUMPKIN))
        assertSame(Items.GLISTERING_MELON_SLICE, GardenService.fruit(Blocks.MELON))
        assertNull(GardenService.fruit(Blocks.CARVED_PUMPKIN))
        assertNull(GardenService.fruit(Blocks.MELON_STEM))
    }

    @Test fun `crossbreeding accepts two distinct parents in either grid and excludes both from the pool`() {
        val a = ItemStack(Items.WHEAT_SEEDS, 3)
        val b = ItemStack(Items.MELON_SEEDS, 5)
        for (size in listOf(4, 9)) {
            val grid = MutableList(size) { ItemStack.EMPTY }
            grid[0] = a
            grid[size-1] = b
            val result = GardenService.options(grid)
            assertEquals(4, result.distinct().size)
            assertFalse(a.item in result || b.item in result)
            assertEquals(3, a.count)
            assertEquals(5, b.count)
            grid[1] = ItemStack(Items.BEETROOT_SEEDS)
            assertTrue(GardenService.options(grid).isEmpty())
        }
        assertTrue(GardenService.options(listOf(a, a)).isEmpty())
        assertTrue(GardenService.options(listOf(a, ItemStack(Items.CARROT))).isEmpty())
        assertTrue(GardenService.options(listOf(a)).isEmpty())
    }

    @Test fun `backstab uses target facing instead of attacker look and ignores height`() {
        assertTrue(RiskPerks.behind(0f, Vec3(0.0, 2.0, -1.0)))
        assertFalse(RiskPerks.behind(0f, Vec3(0.0, 0.0, 1.0)))
        assertTrue(RiskPerks.behind(90f, Vec3(1.0, 0.0, 0.0)))
        assertFalse(RiskPerks.behind(0f, Vec3(1.0, 0.0, 0.0)))
        assertFalse(RiskPerks.behind(180f, Vec3.ZERO))
    }

    @Test fun `inventory health excludes hotbar armor and offhand`() {
        val inv = MutableList(41) { ItemStack.EMPTY }
        assertEquals(27, RiskPerks.emptyMain(inv))
        for (i in 0..8) inv[i] = ItemStack(Items.STONE)
        inv[40] = ItemStack(Items.SHIELD)
        assertEquals(27, RiskPerks.emptyMain(inv))
        inv[9] = ItemStack(Items.DIRT, 64)
        assertEquals(26, RiskPerks.emptyMain(inv))
        for (i in 9..35) inv[i] = ItemStack(Items.STONE)
        assertEquals(0, RiskPerks.emptyMain(inv))
    }

    @Test fun `level cost is vanilla ten to eleven at any level`() {
        assertEquals(7 + 10 * 2, RiskPerks.XP_COST)
        assertEquals(0.0, RiskPerks.levelBonus(0))
        assertEquals(0.3, RiskPerks.levelBonus(10), 1e-9)
        assertEquals(1.5, RiskPerks.levelBonus(50), 1e-9)
        assertTrue(ArtisanPerks.Endurance.id in PerkDownsideSuppression.ELIGIBLE)
        assertTrue(HunterPerks.Levelism.id in PerkDownsideSuppression.ELIGIBLE)
    }

    @Test fun `only temporary barriers carry the marker and replacement blocks survive cleanup`() {
        val initial = TemporaryTerrain.stack(16)
        assertEquals(16, initial.count)
        assertTrue(TemporaryTerrain.marked(initial.copy()))
        assertFalse(TemporaryTerrain.marked(ItemStack(Items.BARRIER)))
        assertEquals(600L, TemporaryTerrain.STEP_TICKS)
        assertSame(Blocks.AIR, TemporaryTerrain.restore(Blocks.BARRIER, 600))
        assertSame(Blocks.WATER, TemporaryTerrain.restore(Blocks.FROSTED_ICE, -200))
        assertNull(TemporaryTerrain.restore(Blocks.STONE, 600))
        assertNull(TemporaryTerrain.restore(Blocks.BARRIER, -200))
        assertNull(TemporaryTerrain.restore(Blocks.ICE, -200))
    }

    @Test fun `ruins target three special block types only`() {
        for (b in listOf(Blocks.SPAWNER, Blocks.TRIAL_SPAWNER, Blocks.VAULT)) assertTrue(RelicService.ruin(b))
        assertFalse(RelicService.ruin(Blocks.CHEST))
        assertFalse(RelicService.ruin(Blocks.SUSPICIOUS_SAND))
    }

    @Test fun `map groups merge structure variants and wrap in either direction`() {
        fun group(path: String) = Exploration.group(Identifier.withDefaultNamespace(path))
        assertEquals("village", group("village_plains"))
        assertEquals(group("shipwreck"), group("shipwreck_beached"))
        assertEquals(group("ruined_portal"), group("ruined_portal_nether"))
        val list = listOf("village", "mineshaft", "shipwreck")
        assertEquals("village", Exploration.cycle(list, "shipwreck", true))
        assertEquals("shipwreck", Exploration.cycle(list, "village", false))
        assertTrue(Exploration.fallback("monument").isNotEmpty())
    }

    @Test fun `ordinary maps do not switch and only red crosses are treasure`() {
        val map = ItemStack(Items.FILLED_MAP)
        assertNull(Exploration.selected(map))
        assertNull(Exploration.marker(map))
        MapItemSavedData.addTargetDecoration(map, BlockPos(1, 50, 2), "test", MapDecorationTypes.TARGET_POINT)
        assertNull(Exploration.marker(map))
        MapItemSavedData.addTargetDecoration(map, BlockPos(-105, 41, 71), "x", MapDecorationTypes.RED_X)
        val target = assertNotNull(Exploration.marker(map))
        assertEquals(-105, target.x)
        assertEquals(71, target.z)
        val atlas = ItemStack(Items.FILLED_MAP)
        Exploration.select(atlas, "village")
        assertEquals("village", Exploration.selected(atlas.copy()))
        assertNull(Exploration.selected(map))
    }

    @Test fun `search ignores spent treasure and nearer non treasure starts`() {
        val search = NavigatorService.Search(BlockPos.ZERO) { it.id.path == "buried_treasure" && it.pos.x != 4 }
        fun at(x: Int, name: String) = NavigatorService.Target(Identifier.withDefaultNamespace(name), BlockPos(x, 0, 0))
        search.consider(listOf(at(4,"buried_treasure"), at(6,"village"), at(400,"buried_treasure"), at(170,"buried_treasure")))
        assertEquals(170, search.best?.pos?.x)
    }

    @Test fun `atlas scroll transmits direction only`() {
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
        try {
            for (direction in listOf(true, false)) {
                AtlasScroll.CODEC.encode(buf, AtlasScroll(direction))
                assertEquals(1, buf.readableBytes())
                assertEquals(direction, AtlasScroll.CODEC.decode(buf).forward)
            }
        } finally { buf.release() }
    }

    @Test fun `vanilla hooks cover both grids regeneration projectiles and durability`() {
        fun methods(path: String) = ClassFile.of().parse(checkNotNull(javaClass.getResourceAsStream(
            "/net/minecraft/world/$path.class")).use { it.readBytes() }).methods()
        fun calls(path: String, call: String) = methods(path).flatMap { method ->
            method.code().map { code -> code.filterIsInstance<InvokeInstruction>() }.orElse(emptyList())
        }.count { it.name().equalsString(call) }
        assertTrue(calls("inventory/InventoryMenu", "slotChangedCraftingGrid") > 0)
        assertTrue(calls("inventory/CraftingMenu", "slotChangedCraftingGrid") > 0)
        assertEquals(2, calls("food/FoodData", "addExhaustion"))
        for ((path, name) in listOf("inventory/ResultSlot" to "getRemainingItems",
            "entity/projectile/ThrowableProjectile" to "tick", "item/ItemStack" to "processDurabilityChange",
            "entity/player/Player" to "getXpNeededForNextLevel"))
            assertEquals(1, methods(path).count { it.methodName().equalsString(name) })
    }
}
