package com.randomperks.game

import java.lang.classfile.ClassFile
import java.lang.classfile.Instruction
import java.lang.classfile.Opcode
import java.lang.classfile.instruction.InvokeInstruction
import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ActionSettlementTest {
    // 不加载世界也能检查调用处有没有直接丢掉原版的成功标志。
    private fun checkResult(owner: String, method: String, call: String) {
        val path = "/com/randomperks/$owner.class"
        val bytes = checkNotNull(javaClass.getResourceAsStream(path)).use { it.readBytes() }
        val model = ClassFile.of().parse(bytes).methods().single { it.methodName().equalsString(method) }
        val code = model.code().orElseThrow().filterIsInstance<Instruction>()
        val calls = code.indices.filter { (code[it] as? InvokeInstruction)?.name()?.equalsString(call) == true }
        assertTrue(calls.isNotEmpty(), path)
        for (index in calls) assertNotEquals(Opcode.POP, code[index + 1].opcode(), path)
    }

    @Test
    fun `clock checks teleport result before settling`() {
        checkResult("game/WaypointService", "handleUse", "teleportTo")
    }

    @Test
    fun `iron drops check entity insertion before counting a trigger`() {
        checkResult("perk/content/HunterPerks\$StrikeIron", "onHit", "addFreshEntity")
    }

    @Test fun `flying cat checks both rocket insertion and passenger mounting`() {
        checkResult("game/FlyingCatService", "launch", "addFreshEntity")
        checkResult("game/FlyingCatService", "launch", "startRiding")
    }

    @Test
    fun `summoning checks actual entity insertion`() {
        for ((owner, method) in mapOf(
            "HarvestPerks\$SummonHorse" to "summon",
            "HarvestPerks\$HappyGhast" to "onActivate",
            "SeekerPerks\$WanderingTrader" to "spawnAt",
            "SeekerPerks\$OldPriest" to "spawnAt",
            "SummonPerks\$Insomnia" to "handleTargetPick",
            "HunterPerks\$CallLightning" to "strike",
            "HunterPerks\$Nuclear" to "spawnChargedCreeper",
        )) checkResult("perk/content/$owner", method, "addFreshEntity")
    }
}
