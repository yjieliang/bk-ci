/*
 * Tencent is pleased to support the open source community by making BK-CI 蓝鲸持续集成平台 available.
 *
 * Copyright (C) 2019 Tencent.  All rights reserved.
 *
 * BK-CI 蓝鲸持续集成平台 is licensed under the MIT license.
 *
 * A copy of the MIT License is included in this file.
 *
 *
 * Terms of the MIT License:
 * ---------------------------------------------------
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
 * rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of
 * the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
 * LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN
 * NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.tencent.devops.common.pipeline.utils

import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.BuildFormValue
import com.tencent.devops.common.pipeline.pojo.TemplateVariable
import com.tencent.devops.common.pipeline.pojo.`var`.NotifyTriggerTypeEnum
import com.tencent.devops.common.pipeline.pojo.`var`.OverrideTransitionAction
import com.tencent.devops.common.pipeline.pojo.`var`.ResourceGroupPublishSnapshot
import com.tencent.devops.common.pipeline.pojo.`var`.StartupVarCheckItem
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyRecipient
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyResourceRef
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyVarItem
import com.tencent.devops.common.pipeline.pojo.`var`.VarImpactEffectEnum
import com.tencent.devops.common.pipeline.pojo.`var`.VarOverrideStateEnum
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PublicVarNewRuleUtilsTest {

    private fun prop(
        id: String,
        defaultValue: Any? = "",
        type: BuildFormPropertyType = BuildFormPropertyType.STRING,
        required: Boolean = true,
        constant: Boolean? = false,
        varGroupName: String? = null,
        options: List<String>? = null,
        sensitive: Boolean? = false,
        valueNotEmpty: Boolean? = false
    ): BuildFormProperty = BuildFormProperty(
        id = id,
        name = id,
        required = required,
        constant = constant,
        type = type,
        defaultValue = defaultValue ?: "",
        options = options?.map { BuildFormValue(key = it, value = it) },
        desc = null,
        repoHashId = null,
        relativePath = null,
        scmType = null,
        containerType = null,
        glob = null,
        properties = null,
        valueNotEmpty = valueNotEmpty,
        sensitive = sensitive,
        varGroupName = varGroupName
    )

    @Test
    fun convertValueAndValidationRoundtripIdempotentTest() {
        val cases = listOf(
            Triple(prop("B1", defaultValue = true, type = BuildFormPropertyType.BOOLEAN), "true", true),
            Triple(prop("B2", defaultValue = true, type = BuildFormPropertyType.BOOLEAN), "false", false),
            Triple(prop("M1", defaultValue = "gz", type = BuildFormPropertyType.MULTIPLE, options = listOf("gz", "sh")), listOf("gz", "sh"), "gz,sh"),
            Triple(prop("M2", defaultValue = "gz", type = BuildFormPropertyType.MULTIPLE, options = listOf("gz", "sh")), "gz,sh", "gz,sh"),
            Triple(prop("E1", defaultValue = "dev", type = BuildFormPropertyType.ENUM, options = listOf("dev", "test")), "test", "test"),
            Triple(prop("S1", defaultValue = "x"), "", ""),
            Triple(prop("S2", defaultValue = "x"), "0", "0"),
            Triple(prop("P1", defaultValue = "p", type = BuildFormPropertyType.PASSWORD), "secret", "secret")
        )
        cases.forEach { (prop, rawValue, expectedOnce) ->
            assertTrue(PublicVarOverrideUtils.isValueValidWithRequired(prop, rawValue), "raw must be valid for ${prop.id}")
            if (rawValue == null) throw IllegalStateException("test rawValue is null")
            val once = PublicVarOverrideUtils.convertValue(prop, rawValue)
            val twice = PublicVarOverrideUtils.convertValue(prop, once)
            assertEquals(expectedOnce, once)
            assertEquals(once, twice, "convertValue 两次必须幂等: ${prop.id}")
            assertTrue(PublicVarOverrideUtils.isValueValidWithRequired(prop, once), "转换后仍需通过有效性校验: ${prop.id}")
        }
    }

    @Test
    fun templateInvalidRestoreAndInstanceUpgradeCompatibilityTest() {
        val enumProp = prop("IMG", defaultValue = "optA", type = BuildFormPropertyType.ENUM, options = listOf("optA", "optB"))
        val restored = PublicVarInstanceVarUtils.resolveTemplateInvalidRestore(enumProp, "optB")
        assertTrue(restored.restored)
        assertEquals("optB", restored.restoredValue)
        assertFalse(restored.needUserReset)

        val invalidOriginal = PublicVarInstanceVarUtils.resolveTemplateInvalidRestore(enumProp, "notOption")
        assertFalse(invalidOriginal.restored)
        assertTrue(invalidOriginal.needUserReset)
        assertNull(invalidOriginal.restoredValue)

        val oldParams = listOf(
            prop("A", varGroupName = "g1", defaultValue = "aDef"),
            prop("B", varGroupName = "g1", defaultValue = "bDef"),
            prop("D", varGroupName = "g1", defaultValue = "dDef")
        )
        val newParams = listOf(
            prop("A", varGroupName = null, defaultValue = "aNewTpl"),
            prop("B", varGroupName = "g2", defaultValue = "okB", type = BuildFormPropertyType.ENUM, options = listOf("okB")),
            prop("C", varGroupName = "g2", defaultValue = "cTplDef")
        )
        val instVars = listOf(
            TemplateVariable(key = "A", value = "keepVal"),
            TemplateVariable(key = "B", value = "badB"),
            TemplateVariable(key = "C", value = null),
            TemplateVariable(key = "D", value = "orphanD")
        )
        val plan = PublicVarInstanceUpgradeUtils.planUpgrade(
            oldGroupNames = listOf("g1"),
            newGroupNames = listOf("g2"),
            oldTemplateParams = oldParams,
            newTemplateParams = newParams,
            instanceTemplateVariables = instVars
        )
        assertEquals(listOf("g1 -> g2"), plan.replacedGroups)
        assertTrue(plan.groupChangeNotes.isNotEmpty())
        val byVar = plan.decisions.associateBy { it.varName }
        assertEquals(PublicVarInstanceUpgradeUtils.ACTION_KEEP_INSTANCE, byVar["A"]!!.action)
        assertEquals("keepVal", byVar["A"]!!.effectiveValue)
        assertEquals(PublicVarInstanceUpgradeUtils.ACTION_FOLLOW_TEMPLATE, byVar["B"]!!.action)
        assertEquals("okB", byVar["B"]!!.effectiveValue)
        assertEquals(PublicVarInstanceUpgradeUtils.ACTION_FOLLOW_TEMPLATE, byVar["C"]!!.action)
        assertEquals(PublicVarInstanceUpgradeUtils.ACTION_REMOVE_VAR, byVar["D"]!!.action)
    }

    @Test
    fun overrideStateAndEmptyValueSemanticsTest() {
        val strProp = prop("V", defaultValue = "groupDef", required = true, valueNotEmpty = false)
        val emptyOverride = PublicVarOverrideUtils.computeOverrideState(
            prop = strProp, hasOverride = true, overrideValue = ""
        )
        assertEquals(VarOverrideStateEnum.OVERRIDE, emptyOverride.state)
        assertTrue(emptyOverride.emptyValue)
        assertEquals("", emptyOverride.effectiveValue)

        val falseOverride = PublicVarOverrideUtils.computeOverrideState(
            prop = prop("B", defaultValue = true, type = BuildFormPropertyType.BOOLEAN),
            hasOverride = true,
            overrideValue = false
        )
        assertEquals(VarOverrideStateEnum.OVERRIDE, falseOverride.state)
        assertFalse(falseOverride.emptyValue)

        val cleared = PublicVarOverrideUtils.computeOverrideState(
            prop = strProp, hasOverride = true, overrideValue = "oldSaved", nonInputCleared = true
        )
        assertEquals(VarOverrideStateEnum.FOLLOW, cleared.state)
        assertEquals("groupDef", cleared.effectiveValue)

        val stale = PublicVarOverrideUtils.computeOverrideState(
            prop = strProp, hasOverride = true, overrideValue = "oldSaved", originRevision = 1, currentRevision = 2
        )
        assertEquals(VarOverrideStateEnum.STALE_REVISION, stale.state)

        val invalid = PublicVarOverrideUtils.computeOverrideState(
            prop = prop("E", defaultValue = "a", type = BuildFormPropertyType.ENUM, options = listOf("a")),
            hasOverride = true,
            overrideValue = "b"
        )
        assertEquals(VarOverrideStateEnum.INVALID, invalid.state)
        assertEquals("b", invalid.savedValue)
    }

    @Test
    fun publishImpactScopeTransitionAndNotifyTriggerTest() {
        val oldVars = listOf(
            prop("A", defaultValue = "dev", type = BuildFormPropertyType.ENUM, options = listOf("dev", "test")),
            prop("B", defaultValue = "oldB"),
            prop("C", defaultValue = "oldC"),
            prop("E", defaultValue = "1", type = BuildFormPropertyType.ENUM, options = listOf("1")),
            prop("F", defaultValue = "f0"),
            prop("S", defaultValue = "sec-old", sensitive = true)
        )
        val newVars = listOf(
            prop("A", defaultValue = "dev", type = BuildFormPropertyType.ENUM, options = listOf("dev")),
            prop("B", defaultValue = "newB"),
            prop("C", defaultValue = "constC", constant = true),
            prop("E", defaultValue = "1", type = BuildFormPropertyType.ENUM, options = listOf("1")),
            prop("F", defaultValue = "f0"),
            prop("S", defaultValue = "plain-new", sensitive = false)
        )
        val snapshots = listOf(
            ResourceGroupPublishSnapshot(
                resourceId = "p1", resourceName = "流水线1", resourceType = "PIPELINE", versionLabel = "V10",
                owner = "alice", refValues = mapOf("A" to "test", "E" to "bad", "F" to "anything")
            ),
            ResourceGroupPublishSnapshot(
                resourceId = "p_draft_only", resourceName = "仅草稿", resourceType = "PIPELINE", versionLabel = "draft",
                owner = "alice", effectivePublished = false, refValues = mapOf("A" to "test")
            ),
            ResourceGroupPublishSnapshot(
                resourceId = "p_fixed", resourceName = "固定版", resourceType = "PIPELINE", versionLabel = "V3",
                owner = "bob", groupVersion = 1, refValues = mapOf("A" to "test")
            ),
            ResourceGroupPublishSnapshot(
                resourceId = "tpl1", resourceName = "模板1", resourceType = "TEMPLATE", versionLabel = "V1",
                owner = "carol", refValues = mapOf("A" to "test", "C" to "savedC")
            ),
            ResourceGroupPublishSnapshot(
                resourceId = "tpl1", resourceName = "模板1", resourceType = "TEMPLATE", versionLabel = "V2",
                owner = "carol", refValues = mapOf("A" to "test")
            )
        )
        val result = PublicVarGroupPublishImpactUtils.analyzePublishImpact(
            groupName = "g1",
            oldPublishedVars = oldVars,
            newDraftVars = newVars,
            snapshots = snapshots,
            pendingConfirmVarNames = setOf("F")
        )
        assertTrue(result.impacts.none { it.resourceId == "p_draft_only" })
        assertTrue(result.impacts.none { it.resourceId == "p_fixed" })

        // p1: A 原本有效本次失效（计入流水线失效 1 个且通知）；E 持续失效（计入失效但 resourceId p1 已计）；F 待确认不计失效
        // tpl1: V1 和 V2 分别各算 1 个失效模板版本 => 失效模板版本数为 2
        assertEquals(1, result.summary.invalidPipelineCount)
        assertEquals(2, result.summary.invalidTemplateVersionCount)
        assertEquals(1, result.summary.pendingConfirmCount)
        assertTrue(result.summary.willNotifyOwners)

        val impacts = result.impacts.filter { it.resourceId == "p1" }.associateBy { it.varName }
        assertEquals(VarImpactEffectEnum.DEFAULT_INVALID, impacts["A"]!!.effect)
        assertTrue(impacts["A"]!!.notifyRequired)
        assertEquals(VarImpactEffectEnum.DEFAULT_INVALID, impacts["E"]!!.effect)
        assertFalse(impacts["E"]!!.notifyRequired)
        assertEquals(VarImpactEffectEnum.PENDING_CONFIRM, impacts["F"]!!.effect)

        val tplV1C = result.impacts.first { it.resourceId == "tpl1" && it.versionLabel == "V1" && it.varName == "C" }
        assertEquals(VarImpactEffectEnum.USE_GROUP_VALUE, tplV1C.effect)
        assertTrue(tplV1C.notifyRequired)

        val clearTransition = result.transitions.first {
            it.resourceKey == "TEMPLATE:tpl1:V1" && it.varName == "C"
        }
        assertEquals(OverrideTransitionAction.MARK_CLEARED_NO_REVIVE, clearTransition.action)

        val sensChange = result.changes.first { it.varName == "S" }
        assertTrue(sensChange.sensitiveMaskedBoth)
        assertEquals("******", sensChange.oldDefaultValue)
        assertEquals("******", sensChange.newDefaultValue)
    }

    @Test
    fun notificationMergePermissionAndTruncationTest() {
        val items = listOf(
            VarGroupNotifyVarItem(
                varName = "PWD_VAR",
                triggerType = NotifyTriggerTypeEnum.OVERRIDE_INVALIDATED,
                oldValue = "top-secret-pwd",
                newValue = "new-group-val",
                sensitive = true,
                changeDescWithoutValue = "PWD_VAR 的单独默认值已失效",
                affectedResources = listOf(
                    VarGroupNotifyResourceRef("p1", "流水线甲", "PIPELINE", "V1", "alice"),
                    VarGroupNotifyResourceRef("t1", "模板甲", "TEMPLATE", "V2", "alice"),
                    VarGroupNotifyResourceRef("p2", "流水线乙", "PIPELINE", "V5", "bob")
                )
            ),
            VarGroupNotifyVarItem(
                varName = "PLAIN_VAR",
                triggerType = NotifyTriggerTypeEnum.NON_INPUT_DISABLED,
                oldValue = "plain-visible-val",
                newValue = "fixed-by-group",
                sensitive = false,
                changeDescWithoutValue = "PLAIN_VAR 入参转为非入参",
                affectedResources = listOf(
                    VarGroupNotifyResourceRef("p1", "流水线甲", "PIPELINE", "V1", "alice"),
                    VarGroupNotifyResourceRef("p2", "流水线乙", "PIPELINE", "V5", "bob")
                )
            )
        )
        val msgs = PublicVarGroupNotifyUtils.buildMergedNotifications(
            projectId = "proj1",
            groupName = "grp1",
            releaseVersion = "V3.0.0",
            publisher = "publisherA",
            releaseTime = "2026-12-28 12:00:00",
            items = items,
            recipients = listOf(
                VarGroupNotifyRecipient("alice", canViewGroup = true),
                VarGroupNotifyRecipient("bob", canViewGroup = false),
                VarGroupNotifyRecipient("carol", canViewGroup = true)
            ),
            wecomMaxLength = 4500
        )
        // carol 名下无受影响资源，不收到空通知
        assertEquals(setOf("alice", "bob"), msgs.map { it.recipient }.toSet())
        val aliceMsg = msgs.first { it.recipient == "alice" }
        val bobMsg = msgs.first { it.recipient == "bob" }

        assertTrue(aliceMsg.wecomMessage.contains("proj1") && aliceMsg.wecomMessage.contains("V3.0.0"))
        assertTrue(aliceMsg.wecomMessage.contains("2026-12-28 12:00:00"))
        assertEquals(1, aliceMsg.wecomMessage.split("PWD_VAR 的单独默认值已失效").size - 1)
        assertEquals(1, aliceMsg.emailMessage.split("PWD_VAR 的单独默认值已失效").size - 1)

        assertTrue(aliceMsg.wecomMessage.contains("流水线甲") && aliceMsg.wecomMessage.contains("模板甲"))
        assertFalse(aliceMsg.wecomMessage.contains("流水线乙"))
        // 敏感双侧脱敏：有权限也不展示原敏感值
        assertFalse(aliceMsg.wecomMessage.contains("top-secret-pwd"))
        assertTrue(aliceMsg.wecomMessage.contains("******"))
        // 非敏感有权限可见前后值，无权限仅说明变更类型
        assertTrue(aliceMsg.wecomMessage.contains("plain-visible-val"))
        assertFalse(bobMsg.wecomMessage.contains("plain-visible-val"))
        assertFalse(bobMsg.wecomMessage.contains("top-secret-pwd"))
        assertTrue(bobMsg.wecomMessage.contains("流水线乙"))
        assertTrue(bobMsg.wecomMessage.contains("/console/pipeline/proj1/p2"))

        val truncatedMsgs = PublicVarGroupNotifyUtils.buildMergedNotifications(
            projectId = "proj1",
            groupName = "grp1",
            releaseVersion = "V3.0.0",
            publisher = "publisherA",
            releaseTime = "2026-12-28 12:00:00",
            items = items,
            recipients = listOf(VarGroupNotifyRecipient("alice", canViewGroup = true)),
            wecomMaxLength = 430
        )
        val t = truncatedMsgs.single()
        assertTrue(t.wecomTruncated)
        assertTrue(t.wecomMessage.length <= 430)
        assertTrue(t.wecomMessage.contains("邮件") || t.wecomMessage.contains("摘要"))
        assertTrue(t.emailMessage.contains("/console/template/proj1/t1"))
        assertTrue(t.emailMessage.length > t.wecomMessage.length)
    }

    @Test
    fun startupCheckFiveRowMatrixTest() {
        val reqItem = StartupVarCheckItem(
            prop = prop("REQ_ENUM", defaultValue = "good", type = BuildFormPropertyType.ENUM, options = listOf("good"), required = true),
            overrideInvalid = true,
            invalidReason = "组选项由 good,bad 收窄为 good"
        )
        val optItem = StartupVarCheckItem(
            prop = prop("OPT_STR", defaultValue = "oldOpt", required = false),
            overrideInvalid = true
        )

        // 1. 手动必填未提供有效值 -> 阻止
        val r1 = PublicVarStartupCheckUtils.checkStartupItems(listOf(reqItem, optItem), emptyMap(), "MANUAL")
        assertFalse(r1.allowed)
        assertTrue(r1.errors.any { it.varName == "REQ_ENUM" && it.code == "STARTUP_REQUIRED_VALUE_MISSING" })
        assertTrue(r1.previewNotes.isNotEmpty())

        // 2. 手动非必填留空 -> 允许且本次使用空值，且不修改原 prop.defaultValue
        val r2 = PublicVarStartupCheckUtils.checkStartupItems(listOf(optItem), emptyMap(), "MANUAL")
        assertTrue(r2.allowed)
        assertEquals(listOf("OPT_STR"), r2.useEmptyValueVarNames)
        assertEquals("", r2.effectiveInputs["OPT_STR"])
        assertEquals("oldOpt", optItem.prop.defaultValue)

        // 3. 显式传入有效值 -> 允许使用显式值
        val r3 = PublicVarStartupCheckUtils.checkStartupItems(
            listOf(reqItem), mapOf("REQ_ENUM" to "good"), "MANUAL"
        )
        assertTrue(r3.allowed)
        assertEquals("good", r3.effectiveInputs["REQ_ENUM"])

        // 4. 显式传入无效值 -> 阻止且不回退默认值
        val r4 = PublicVarStartupCheckUtils.checkStartupItems(
            listOf(reqItem), mapOf("REQ_ENUM" to "bad"), "MANUAL"
        )
        assertFalse(r4.allowed)
        assertEquals("STARTUP_EXPLICIT_VALUE_INVALID", r4.errors.single().code)
        assertFalse(r4.effectiveInputs.containsKey("REQ_ENUM"))

        // 5. 自动触发未传入（即使非必填）-> 阻止；显式传入有效值 -> 允许
        val r5 = PublicVarStartupCheckUtils.checkStartupItems(listOf(optItem), emptyMap(), "AUTO")
        assertFalse(r5.allowed)
        assertEquals("STARTUP_AUTO_PARAM_MISSING", r5.errors.single().code)
        val r6 = PublicVarStartupCheckUtils.checkStartupItems(
            listOf(optItem), mapOf("OPT_STR" to "runtimeOk"), "AUTO"
        )
        assertTrue(r6.allowed)
    }

    @Test
    fun yamlReconcileAndWritebackRulesTest() {
        val props = mapOf(
            "IMG" to prop("IMG", defaultValue = "img:1", valueNotEmpty = false),
            "ENV" to prop("ENV", defaultValue = "prod", type = BuildFormPropertyType.ENUM, options = listOf("prod")),
            "BOOL" to prop("BOOL", defaultValue = true, type = BuildFormPropertyType.BOOLEAN),
            "CONST" to prop("CONST", defaultValue = "fixed", constant = true),
            "PWD" to prop("PWD", defaultValue = "init", sensitive = true)
        )
        val existing = mapOf("IMG" to "old-img", "ENV" to "test", "PWD" to "real-secret")
        val sameRepeated = PublicVarOverrideUtils.reconcileYamlGroupValues(
            propByName = props,
            explicitValues = mapOf("IMG" to "old-img", "ENV" to "test", "PWD" to "******", "BOOL" to false),
            existingValues = existing
        )
        assertTrue(sameRepeated.valid)
        assertEquals("test", sameRepeated.acceptedOverrides["ENV"])
        assertTrue("ENV" in sameRepeated.keptExistingInvalidVarNames)
        assertEquals("real-secret", sameRepeated.acceptedOverrides["PWD"])
        assertEquals(false, sameRepeated.acceptedOverrides["BOOL"])
        assertEquals(listOf("PWD"), sameRepeated.skippedMaskVarNames)

        // 新提交不合法值导致 valid=false（上层整体不落地）
        val badNew = PublicVarOverrideUtils.reconcileYamlGroupValues(
            propByName = props,
            explicitValues = mapOf("ENV" to "totally-new-bad", "IMG" to "new-ok"),
            existingValues = existing
        )
        assertFalse(badNew.valid)
        assertTrue(badNew.invalidNewEntries.isNotEmpty())

        // 空字符串 "" 是有效覆盖值且写回保留
        val emptyValid = PublicVarOverrideUtils.reconcileYamlGroupValues(
            propByName = props,
            explicitValues = mapOf("IMG" to ""),
            existingValues = existing
        )
        assertTrue(emptyValid.valid)
        assertEquals("", emptyValid.acceptedOverrides["IMG"])

        // 写回默认清理不再生效的 CONST（非入参）与 GONE（已删除变量），保留失效原配置 ENV 与 ""
        val wb = PublicVarOverrideUtils.valuesForYamlWriteback(
            propByName = props,
            overrides = mapOf("IMG" to "", "ENV" to "test", "CONST" to "x", "GONE" to "y"),
            nonInputClearedVarNames = emptySet()
        )
        assertEquals(mapOf("IMG" to "", "ENV" to "test"), wb.values)
        assertEquals(setOf("CONST", "GONE"), wb.cleanedVarNames.toSet())

        // mergeBackfill 软回填对失效项自动裁剪不报错
        val backfill = PublicVarOverrideUtils.reconcileYamlGroupValues(
            propByName = props,
            explicitValues = null,
            existingValues = existing,
            mergeBackfillValues = mapOf("IMG" to "backfill-img", "ENV" to "test")
        )
        assertTrue(backfill.valid)
        assertEquals(mapOf("IMG" to "backfill-img"), backfill.acceptedOverrides)
    }
}
