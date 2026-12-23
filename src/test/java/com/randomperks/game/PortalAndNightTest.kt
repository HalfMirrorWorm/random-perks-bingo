package com.randomperks.game

import com.randomperks.network.PortalShot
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
import net.minecraft.world.item.Items
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import java.lang.classfile.ClassFile
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.*

class PortalAndNightTest {
    @BeforeTest fun init() = TestItemRegistry.load()

    @Test fun `five perks keep first aid and vampire separate`() {
        assertEquals(PerkRarity.GREEN, SwiftPerks.SnowBoots.rarity)
        assertEquals(PerkRarity.PURPLE, SummonPerks.WolfPack.rarity)
        assertEquals(PerkRarity.GOLD, ArtisanPerks.PortalGun.rarity)
        assertNotEquals(HunterPerks.Vampire.id, HunterPerks.Vampirism.id)
        for (perk in listOf(HunterPerks.Vampirism, ArtisanPerks.Multitask)) {
            assertEquals(PerkRarity.RED, perk.rarity)
            assertTrue(perk.id in PerkDownsideSuppression.ELIGIBLE)
        }
    }

    @Test fun `snow shoes include layered snow and red sand but not ice or soul soil`() {
        for (block in listOf(Blocks.SNOW, Blocks.SNOW_BLOCK, Blocks.POWDER_SNOW, Blocks.SAND,
            Blocks.RED_SAND, Blocks.MUD, Blocks.SOUL_SAND)) assertTrue(NightAndPack.terrain(block))
        for (block in listOf(Blocks.ICE, Blocks.SOUL_SOIL, Blocks.PACKED_MUD, Blocks.STONE))
            assertFalse(NightAndPack.terrain(block))
    }

    @Test fun `wolves stack additively including the first wolf`() {
        assertEquals(0.0, NightAndPack.bonus(0))
        assertEquals(0.1, NightAndPack.bonus(1))
        assertEquals(0.5, NightAndPack.bonus(5))
        assertEquals(1.1, NightAndPack.bonus(11))
    }

    @Test fun `vampire follows the night interval each day`() {
        for (day in listOf(0L, 24000L, 2400000L)) {
            assertFalse(NightAndPack.isNight(day + 12999))
            assertTrue(NightAndPack.isNight(day + 13000))
            assertTrue(NightAndPack.isNight(day + 22999))
            assertFalse(NightAndPack.isNight(day + 23000))
        }
    }

    private fun faces(): List<PortalFace> = Direction.entries.flatMap { outward ->
        val vertical = if (outward.axis == Direction.Axis.Y) Direction.Plane.HORIZONTAL.toList() else listOf(Direction.UP)
        vertical.map { PortalFace(BlockPos(5, 61, -9), outward, it, false) }
    }

    @Test fun `all 144 orientation pairs preserve speed round trip and emerge outward`() {
        val sides = faces()
        assertEquals(12, sides.size)
        for (a in sides) for (b in sides) {
            val velocity = a.out.scale(-1.7).add(a.across.scale(0.24)).add(a.vertical.scale(0.7))
            val result = a.turn(velocity, b)
            assertEquals(velocity.length(), result.length(), 1e-9)
            assertEquals(1.7, result.dot(b.out), 1e-9)
            assertTrue(b.turn(result, a).distanceTo(velocity) < 1e-9)
            assertTrue(a.turn(a.out.scale(-1.0), b).distanceTo(b.out) < 1e-9)
        }
    }

    @Test fun `wall floor and ceiling exits put the entire bounding box outside the wall`() {
        for (face in faces()) for (exit in faces()) {
            for ((w, h) in listOf(0.6 to 1.8, 0.25 to 0.25, 0.9 to 1.35)) {
                val at = face.landing(face.center.add(face.across.scale(0.48)), exit, w, h)
                val center = at.add(0.0, h / 2, 0.0)
                val extent = if (exit.normal.axis == Direction.Axis.Y) h / 2 else w / 2
                assertTrue(exit.distance(center) > extent)
                assertFalse(exit.touching(center, w, h))
            }
        }
    }

    @Test fun `portal ignores back side and adjacent cells and cannot overlap itself`() {
        val face = PortalFace(BlockPos.ZERO, Direction.SOUTH, Direction.UP, false)
        assertTrue(face.touching(face.center.add(0.0, 0.0, 0.31), 0.6, 1.8))
        assertFalse(face.touching(face.center.add(0.0, 0.0, -0.1), 0.6, 1.8))
        assertFalse(face.touching(face.center.add(0.7, 0.0, 0.2), 0.6, 1.8))
        assertTrue(face.overlaps(face.copy(base = face.top, orange = true)))
        assertFalse(face.overlaps(face.copy(base = face.base.east())))
        assertFailsWith<IllegalArgumentException> { face.copy(up = Direction.NORTH) }
    }

    @Test fun `the marked pearl crossbow keeps vanilla crossbows untouched`() {
        val gun = PortalService.gun()
        assertTrue(gun.`is`(Items.CROSSBOW))
        assertTrue(PortalService.marked(gun.copy()))
        assertEquals("random-perks-bingo:pearl_crossbow", gun.get(DataComponents.ITEM_MODEL).toString())
        val ordinary = ItemStack(Items.CROSSBOW).apply { set(DataComponents.CUSTOM_NAME, Component.literal("珍珠弩")) }
        assertFalse(PortalService.marked(ordinary))
        assertFalse(MultitaskService.supported(gun))
        assertTrue(MultitaskService.supported(ordinary))
    }

    @Test fun `portal packets round trip without client supplied landing coordinates`() {
        val buf = RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY))
        try {
            val gates = faces().mapIndexed { i, f -> f.copy(orange = i % 2 == 0) }
            PortalService.codec.encode(buf, gates)
            assertEquals(gates, PortalService.codec.decode(buf))
            for (action in listOf(PortalShot.BLUE, PortalShot.ORANGE, PortalShot.CLEAR)) {
                PortalShot.CODEC.encode(buf, PortalShot(action))
                assertEquals(1, buf.readableBytes())
                assertEquals(action, PortalShot.CODEC.decode(buf).action)
            }
            assertEquals(0, buf.readableBytes())
        } finally { buf.release() }
    }

    @Test fun `multitask keeps three out of four use ticks and never auto fires consumable projectiles`() {
        for (start in 0..3) assertEquals(75, (start until start + 100).count(MultitaskService::progress))
        for (item in listOf(Items.BOW, Items.SHIELD, Items.TRIDENT, Items.APPLE, Items.POTION))
            assertTrue(MultitaskService.supported(ItemStack(item)), "$item")
        for (item in listOf(Items.TNT, Items.ENDER_PEARL, Items.DIAMOND_PICKAXE, Items.SNOWBALL))
            assertFalse(MultitaskService.supported(ItemStack(item)))
    }

    @Test fun `offhand use cannot transfer its charge to another stack or survive cancellation`() {
        val held = ItemStack(Items.BOW)
        assertTrue(MultitaskService.sameUse(held, held, true, false))
        assertFalse(MultitaskService.sameUse(held, held.copy(), true, false))
        assertFalse(MultitaskService.sameUse(held, held, false, false))
        assertFalse(MultitaskService.sameUse(held, held, true, true))
        held.shrink(1)
        assertFalse(MultitaskService.sameUse(held, held, true, false))
    }

    @Test fun `vanilla hooks keep release and shield damage on the intended hand`() {
        fun methods(path: String) = ClassFile.of().parse(checkNotNull(javaClass.getResourceAsStream(
            "/net/minecraft/$path.class")).use { it.readBytes() }).methods()
        fun count(path: String, method: String, name: String) =
            methods(path).single { it.methodName().equalsString(method) }.code().orElseThrow()
                .filterIsInstance<InvokeInstruction>().count { it.name().equalsString(name) }
        val client = "client/Minecraft"
        assertEquals(2, count(client, "handleKeybinds", "isUsingItem"))
        assertEquals(1, count(client, "continueAttack", "isUsingItem"))
        assertEquals(1, count(client, "startUseItem", "isDestroying"))
        val living = "world/entity/LivingEntity"
        assertEquals(1, count(living, "applyItemBlocking", "getUsedItemHand"))
        for (name in listOf("updateUsingItem", "releaseUsingItem", "stopUsingItem", "startUsingItem",
            "getUsedItemHand", "getItemBlockingWith")) assertEquals(1, methods(living).count { it.methodName().equalsString(name) })
        assertEquals(1, methods("world/entity/projectile/Projectile").count { it.methodName().equalsString("hitTargetOrDeflectSelf") })
    }
}
