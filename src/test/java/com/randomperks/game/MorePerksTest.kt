package com.randomperks.game

import com.randomperks.network.BuildLine
import com.randomperks.network.MagnetAction
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.*
import io.netty.buffer.Unpooled
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.RegistryAccess
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.storage.loot.BuiltInLootTables
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.*

class MorePerksTest {
    @BeforeTest fun init() = TestItemRegistry.load()

    @Test fun `all ten new perks have icons and the chosen rarities`() {
        val groups = mapOf(
            PerkRarity.GREEN to listOf(HarvestPerks.BoneGrowth, HunterPerks.Ricochet, SeekerPerks.SurfaceRoute),
            PerkRarity.BLUE to listOf(HunterPerks.Parry, SeekerPerks.RelicSight),
            PerkRarity.PURPLE to listOf(SeekerPerks.PrivateLoot, SummonPerks.Hypnotist, ArtisanPerks.LineBuilder),
            PerkRarity.GOLD to listOf(ArtisanPerks.Magnet, SummonPerks.BeastTamer)
        )
        for ((rarity, defs) in groups) for (def in defs) {
            assertEquals(rarity, def.rarity)
            assertFalse(def.isOneTime)
            assertFalse(def.icon().isEmpty)
        }
        assertEquals(10, groups.values.flatten().map { it.id }.distinct().size)
    }

    @Test fun `ordinary and anvil renamed debug sticks do not activate the rod`() {
        val stick = ItemStack(Items.DEBUG_STICK)
        assertFalse(MagnetService.marked(stick))
        stick.set(DataComponents.CUSTOM_NAME, Component.literal("磁力棒"))
        assertFalse(MagnetService.marked(stick))
        val rod = MagnetService.rod()
        assertTrue(rod.`is`(Items.DEBUG_STICK))
        assertTrue(MagnetService.marked(rod.copy()))
        rod.remove(DataComponents.CUSTOM_NAME)
        assertTrue(MagnetService.marked(rod))
        assertFalse(MagnetService.marked(rod.transmuteCopy(Items.STICK)))
        assertFalse(MagnetService.marked(ItemStack(Items.DEBUG_STICK)))
    }

    @Test fun `vanilla pick binding dispatches to the magnet interception point`() {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/net/minecraft/client/Minecraft.class"))
            .use { it.readBytes() }
        val methods = ClassFile.of().parse(bytes).methods()
        assertTrue(methods.any { it.methodName().equalsString("pickBlockOrEntity") && it.methodType().equalsString("()V") })
        val keys = methods.single { it.methodName().equalsString("handleKeybinds") }.code().orElseThrow()
        assertTrue(keys.filterIsInstance<java.lang.classfile.instruction.FieldInstruction>()
            .any { it.name().equalsString("keyPickItem") })
        assertTrue(keys.filterIsInstance<InvokeInstruction>().any { it.name().equalsString("pickBlockOrEntity") })
    }

    @Test fun `magnet keeps distance bounded and excludes protected block kinds`() {
        assertEquals(2.0, MagnetService.range(-20.0))
        assertEquals(16.0, MagnetService.range(100.0))
        assertEquals(8.0, MagnetService.range(8.0))
        assertTrue(MagnetService.movable(Blocks.STONE.defaultBlockState(), 1.5f))
        assertFalse(MagnetService.movable(Blocks.BEDROCK.defaultBlockState(), -1f))
        assertFalse(MagnetService.movable(Blocks.CHEST.defaultBlockState(), 2f))
        assertFalse(MagnetService.movable(Blocks.FURNACE.defaultBlockState(), 2f))
        assertFalse(MagnetService.movable(Blocks.WATER.defaultBlockState(), 0f))
    }

    @Test fun `ricochet travels in steps and stops exactly on its next target`() {
        val target = net.minecraft.world.phys.Vec3(6.5, 0.0, 0.0)
        var at = net.minecraft.world.phys.Vec3.ZERO
        repeat(4) { at = CombatSkills.nextPoint(at, target) }
        assertEquals(6.0, at.x)
        assertEquals(target, CombatSkills.nextPoint(at, target))
        assertEquals(target, CombatSkills.nextPoint(target, target))
    }

    @Test fun `shield has exactly six ticks to parry and eighty ticks of stun`() {
        assertFalse(CombatSkills.withinWindow(-1))
        assertTrue(CombatSkills.withinWindow(0))
        assertTrue(CombatSkills.withinWindow(5))
        assertFalse(CombatSkills.withinWindow(6))
        assertEquals(80, CombatSkills.STUN)
        assertEquals(3, CombatSkills.BOUNCES)
    }

    @Test fun `building line includes the start and respects each stack and all six axes`() {
        val origin = BlockPos(-23, 55, 120)
        for (axis in Direction.entries) {
            val line = LineBuilding.line(origin, origin.relative(axis, 80), 64)
            assertEquals(axis, LineBuilding.direction(line.axis, line.count))
            assertEquals(32, line.count)
            assertEquals(7, LineBuilding.line(origin, origin.relative(axis, 6), 64).count)
            assertEquals(4, LineBuilding.line(origin, origin.relative(axis, 24), 4).count)
        }
        assertEquals(1, LineBuilding.line(origin, origin, 64).count)
        assertEquals(Direction.WEST.ordinal, LineBuilding.line(origin, origin.offset(-6, 2, 3), 64).axis)
        for (axis in listOf(-1, 6, 30)) assertNull(LineBuilding.direction(axis, 5))
        for (count in listOf(-1, 0, 1, 33)) assertNull(LineBuilding.direction(0, count))
        assertSame(Blocks.STONE, LineBuilding.block(ItemStack(Items.STONE)))
        assertNull(LineBuilding.block(ItemStack(Items.CHEST)))
        assertNull(LineBuilding.block(ItemStack(Items.DIAMOND_SWORD)))
    }

    @Test fun `new action packets round trip without client supplied entities or items`() {
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
        try {
            val line = BuildLine(BlockPos(-20, -22, 10000), Direction.SOUTH.ordinal, 32)
            BuildLine.CODEC.encode(buf, line)
            assertEquals(line, BuildLine.CODEC.decode(buf))
            for (n in MagnetAction.GRAB..MagnetAction.FARTHER) {
                val key = MagnetAction(n)
                MagnetAction.CODEC.encode(buf, key)
                assertEquals(key, MagnetAction.CODEC.decode(buf))
            }
            assertEquals(0, buf.readableBytes())
        } finally { buf.release() }
    }

    @Test fun `secondary loot excludes all chests of the original structure family`() {
        val pool = RelicService.otherStructures(BuiltInLootTables.SHIPWRECK_SUPPLY)
        assertFalse(BuiltInLootTables.SHIPWRECK_TREASURE in pool)
        assertTrue(BuiltInLootTables.DESERT_PYRAMID in pool)
        assertFalse(BuiltInLootTables.STRONGHOLD_LIBRARY in RelicService.otherStructures(BuiltInLootTables.STRONGHOLD_CORRIDOR))
        assertFalse(BuiltInLootTables.BURIED_TREASURE in RelicService.otherStructures(BuiltInLootTables.BURIED_TREASURE))
    }

    @Test fun `debug stick permissions shield impact and construction hooks match vanilla methods`() {
        fun clazz(path: String) = ClassFile.of().parse(checkNotNull(javaClass.getResourceAsStream(
            "/net/minecraft/$path.class")).use { it.readBytes() })
        val debug = clazz("world/item/DebugStickItem").methods().single { it.methodName().equalsString("handleInteraction") }
        assertTrue(debug.code().orElseThrow().filterIsInstance<InvokeInstruction>().any {
            it.name().equalsString("canUseGameMasterBlocks")
        })
        val living = clazz("world/entity/LivingEntity").methods()
        val block = living.single { it.methodName().equalsString("getItemBlockingWith") }
        assertEquals(1, block.code().orElseThrow().filterIsInstance<InvokeInstruction>().count {
            it.name().equalsString("blockDelayTicks")
        })
        for (name in listOf("travel", "applyItemBlocking", "jumpFromGround"))
            assertEquals(1, living.count { it.methodName().equalsString(name) })
        for ((path, method) in listOf("world/item/BlockItem" to "place", "world/entity/projectile/Projectile" to "onHit",
                "world/entity/item/FallingBlockEntity" to "tick", "client/MouseHandler" to "onScroll",
                "client/Minecraft" to "startUseItem"))
            assertEquals(1, clazz(path).methods().count { it.methodName().equalsString(method) })
        for ((name, field) in listOf("LootTable" to "pools", "entries/LootItem" to "item",
                "entries/CompositeEntryBase" to "children", "entries/NestedLootTable" to "value"))
            assertEquals(1, clazz("world/level/storage/loot/$name").fields().count { it.fieldName().equalsString(field) })
    }
}
