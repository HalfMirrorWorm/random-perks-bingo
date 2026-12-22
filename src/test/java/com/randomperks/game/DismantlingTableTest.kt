package com.randomperks.game

import com.randomperks.perk.PerkArchetype
import com.randomperks.perk.PerkRarity
import com.randomperks.perk.content.ArtisanPerks
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.CraftingMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ItemStackTemplate
import net.minecraft.world.item.Items
import net.minecraft.world.item.crafting.*
import java.lang.classfile.ClassFile
import kotlin.test.*

class DismantlingTableTest {
    @BeforeTest fun setup() = TestItemRegistry.load()

    private fun holder(id: String, recipe: CraftingRecipe): RecipeHolder<CraftingRecipe> =
        RecipeHolder(ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace(id)), recipe)

    private val common = Recipe.CommonInfo(true)
    private val book = CraftingRecipe.CraftingBookInfo(CraftingBookCategory.MISC, "")

    @Test fun `gold artisan perk uses the vanilla crafting result slot`() {
        val perk = ArtisanPerks.DismantlingTable
        assertEquals(PerkRarity.GOLD, perk.rarity)
        assertEquals(PerkArchetype.ARTISAN, perk.archetype)
        assertFalse(perk.isOneTime)
        assertEquals(0, CraftingMenu.RESULT_SLOT)
        val bytes = checkNotNull(AbstractContainerMenu::class.java.getResourceAsStream("AbstractContainerMenu.class"))
            .use { it.readBytes() }
        val clicked = ClassFile.of().parse(bytes).methods().single { it.methodName().equalsString("clicked") }
        assertEquals("(IILnet/minecraft/world/inventory/ContainerInput;Lnet/minecraft/world/entity/player/Player;)V",
            clicked.methodType().stringValue())
    }

    @Test fun `intact pickaxe returns three iron and two sticks in their original positions`() {
        val pattern = ShapedRecipePattern.of(mapOf(
            'x' to Ingredient.of(Items.IRON_INGOT), 's' to Ingredient.of(Items.STICK)
        ), "xxx", " s ", " s ")
        val recipe = ShapedRecipe(common, book, pattern, ItemStackTemplate(Items.IRON_PICKAXE))
        val plan = assertNotNull(DismantlingTableService.plan(holder("iron_pickaxe", recipe)))
        val pick = ItemStack(Items.IRON_PICKAXE)
        assertTrue(assertNotNull(plan.remaining(pick)).isEmpty)
        assertEquals(listOf(0, 1, 2, 4, 7), plan.grid.indices.filter { !plan.grid[it].isEmpty })
        assertEquals(3, plan.grid.count { it.item === Items.IRON_INGOT })
        assertEquals(2, plan.grid.count { it.item === Items.STICK })
        assertTrue(pattern.matches(plan.input))
        assertTrue(ItemStack.matches(pick, recipe.assemble(plan.input)))
        assertNull(plan.remaining(pick.copy().apply { damageValue = 1 }))
        assertNull(plan.remaining(pick.copy().apply { set(DataComponents.CUSTOM_NAME, Component.literal("custom")) }))
        assertNull(plan.remaining(ItemStack(Items.IRON_AXE)))
    }

    @Test fun `fixed recipe takes a complete batch and narrow patterns keep row spacing`() {
        fun sticks(id: String, material: Ingredient, count: Int) = holder(id, ShapedRecipe(common, book,
            ShapedRecipePattern.of(mapOf('p' to material), "p", "p"), ItemStackTemplate(Items.STICK, count)))
        val main = sticks("stick", Ingredient.of(Items.OAK_PLANKS), 4)
        val other = sticks("stick_from_bamboo_item", Ingredient.of(Items.BAMBOO), 1)
        val index = DismantlingTableService.buildIndex(sequenceOf(other, main))
        val plan = index.getValue(Items.STICK).first()
        assertSame(main, plan.holder)
        assertNull(plan.remaining(ItemStack(Items.STICK, 3)))
        val stack = ItemStack(Items.STICK, 11)
        assertEquals(7, plan.remaining(stack)?.count)
        assertEquals(11, stack.count)
        assertEquals(listOf(0, 3), plan.grid.indices.filter { !plan.grid[it].isEmpty })
        assertTrue(plan.grid.filterNot { it.isEmpty }.all { it.item === Items.OAK_PLANKS && it.count == 1 })
    }

    @Test fun `shapeless outputs consume the full yield and return independent stacks`() {
        val recipe = ShapelessRecipe(common, book, ItemStackTemplate(Items.OAK_PLANKS, 4),
            listOf(Ingredient.of(Items.OAK_LOG)))
        val plan = assertNotNull(DismantlingTableService.plan(holder("oak_planks", recipe)))
        assertNull(plan.remaining(ItemStack(Items.OAK_PLANKS)))
        assertTrue(assertNotNull(plan.remaining(ItemStack(Items.OAK_PLANKS, 4))).isEmpty)
        assertEquals(1, plan.grid.count { !it.isEmpty })
        plan.input.getItem(0).shrink(1)
        assertSame(Items.OAK_LOG, plan.grid.first().item)
    }

    @Test fun `recipes returning buckets and cyclic dyed inputs cannot be dismantled`() {
        val bucket = ShapelessRecipe(common, book, ItemStackTemplate(Items.CAKE),
            listOf(Ingredient.of(Items.MILK_BUCKET)))
        assertNull(DismantlingTableService.plan(holder("cake", bucket)))
        val dye = ShapelessRecipe(common, book, ItemStackTemplate(Items.WOOL.red()),
            listOf(Ingredient.of(Items.WOOL.white()), Ingredient.of(Items.DYE.red())))
        assertNull(DismantlingTableService.plan(holder("dye_red_wool", dye)))
    }
}
