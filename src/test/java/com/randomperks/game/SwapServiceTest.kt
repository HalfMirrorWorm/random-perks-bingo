package com.randomperks.game

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.lang.classfile.ClassFile
import java.lang.classfile.Instruction
import java.lang.classfile.Opcode
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SwapServiceTest {
    @Test
    fun `teleport helper propagates the vanilla result to the countdown`() {
        // 不启动服务器也能检查原版调用的返回值。旧实现会 POP 丢弃结果，再无条件返回 true。
        val bytes = checkNotNull(SwapService::class.java.getResourceAsStream("SwapService.class")).use { it.readBytes() }
        val method = ClassFile.of().parse(bytes).methods().single { it.methodName().equalsString("teleportTo") }
        val instructions = method.code().orElseThrow().filterIsInstance<Instruction>()
        val call = instructions.indices.single { index ->
            val op = instructions[index]
            op is InvokeInstruction && op.owner().asInternalName() == "net/minecraft/server/level/ServerPlayer" &&
                op.name().equalsString("teleportTo")
        }
        assertEquals(Opcode.IRETURN, instructions[call + 1].opcode())
    }

    @Test
    fun `English countdown assigns each player and duration to the correct placeholder`() {
        val messages = messages("en_us")
        fun render(key: String, vararg args: Any) =
            messages.getValue("random-perks-bingo.message.swap_$key").jsonPrimitive.content.format(*args)

        assertTrue("5 seconds" in render("started", 5, "Alex"))
        assertTrue("5 seconds" in render("countdown_start", "Alex", 5))
        assertTrue("4 s" in render("countdown_caster", 4, "Alex"))
        assertTrue("4 s" in render("countdown_target", 4, "Alex"))
    }

    @Test
    fun `both players have localized failure messages distinct from cancellation`() {
        for (lang in listOf("zh_cn", "en_us")) {
            val messages = messages(lang)
            val texts = listOf("failed", "failed_target", "cancelled").map {
                messages.getValue("random-perks-bingo.message.swap_$it").jsonPrimitive.content
            }
            assertTrue(texts.all { it.isNotBlank() && '%' !in it })
            assertEquals(3, texts.distinct().size)
        }
    }

    private fun messages(lang: String) = checkNotNull(
        javaClass.getResourceAsStream("/assets/random-perks-bingo/lang/$lang.json"),
    ).bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
}
