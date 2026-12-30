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

import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.`var`.OverrideTransitionAction
import com.tencent.devops.common.pipeline.pojo.`var`.ResourceGroupPublishSnapshot
import com.tencent.devops.common.pipeline.pojo.`var`.ResourceOverrideTransition
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupPublishImpactItem
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupPublishImpactResult
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupPublishImpactSummary
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupPublishVarChange
import com.tencent.devops.common.pipeline.pojo.`var`.VarImpactEffectEnum
import com.tencent.devops.common.pipeline.pojo.`var`.VarOverrideStateEnum

/**
 * 变量组发布影响预览与发布后默认值状态迁移纯规则（REQ-PL-042 M8/M9/M10 触发判定）。
 * 不修改资源编排 Model，只产出影响明细、统计和状态迁移动作（迁移动作仅涉及状态元数据）。
 */
object PublicVarGroupPublishImpactUtils {

    const val RESOURCE_TYPE_PIPELINE = "PIPELINE"
    const val RESOURCE_TYPE_TEMPLATE = "TEMPLATE"
    const val RESOURCE_TYPE_INSTANCE = "INSTANCE"

    @Suppress("LongMethod")
    fun analyzePublishImpact(
        groupName: String,
        oldPublishedVars: List<BuildFormProperty>,
        newDraftVars: List<BuildFormProperty>,
        snapshots: List<ResourceGroupPublishSnapshot>,
        pendingConfirmVarNames: Set<String> = emptySet()
    ): VarGroupPublishImpactResult {
        val oldById = oldPublishedVars.associateBy { it.id }
        val newById = newDraftVars.associateBy { it.id }

        val changes = mutableListOf<VarGroupPublishVarChange>()
        val orderedIds = (oldPublishedVars.map { it.id } + newDraftVars.map { it.id }).distinct()
        orderedIds.forEach { id ->
            val oldP = oldById[id]
            val newP = newById[id]
            val types = mutableListOf<String>()
            if (oldP == null && newP != null) types.add(VarGroupPublishVarChange.TYPE_ADDED)
            if (oldP != null && newP == null) types.add(VarGroupPublishVarChange.TYPE_REMOVED)
            if (oldP != null && newP != null) {
                if (oldP.defaultValue != newP.defaultValue) types.add(VarGroupPublishVarChange.TYPE_DEFAULT)
                if (oldP.type != newP.type || oldP.options != newP.options ||
                    oldP.required != newP.required || oldP.constant != newP.constant ||
                    oldP.valueNotEmpty != newP.valueNotEmpty
                ) {
                    types.add(VarGroupPublishVarChange.TYPE_PROPERTY)
                }
                if (oldP.sensitive != newP.sensitive) types.add(VarGroupPublishVarChange.TYPE_SENSITIVE)
            }
            if (types.isEmpty()) return@forEach
            val oldSensitive = oldP?.sensitive == true
            val newSensitive = newP?.sensitive == true
            val (oldVal, newVal) = PublicVarOverrideUtils.pairMaskedValues(
                oldSensitive, oldP?.defaultValue, newSensitive, newP?.defaultValue
            )
            changes.add(
                VarGroupPublishVarChange(
                    varName = id,
                    changeTypes = types,
                    oldDefaultValue = oldVal,
                    newDefaultValue = newVal,
                    oldType = oldP?.type?.name,
                    newType = newP?.type?.name,
                    oldOptions = oldP?.options?.map { it.key },
                    newOptions = newP?.options?.map { it.key },
                    oldRequired = oldP?.required,
                    newRequired = newP?.required,
                    sensitiveMaskedBoth = oldSensitive || newSensitive
                )
            )
        }

        // 影响范围：仅动态引用 + 生效正式版本（草稿-only、固定版本引用、历史版本不纳入；模板各已发布版本各自传快照）
        val inScope = snapshots.filter { it.groupVersion == null && it.effectivePublished }
        val impacts = mutableListOf<VarGroupPublishImpactItem>()
        val transitions = mutableListOf<ResourceOverrideTransition>()
        val changedVarNames = changes.map { it.varName }.toSet()

        inScope.forEach { snap ->
            val values = snap.refValues.orEmpty()
            val targetVarIds = (changedVarNames + values.keys).toSet()
            targetVarIds.forEach { varId ->
                val oldProp = oldById[varId]
                val newProp = newById[varId]
                if (oldProp == null && newProp == null) return@forEach
                val hasOverride = values.containsKey(varId) && values[varId] != null &&
                    varId !in snap.clearedNonInputVarNames

                // 未变更且跟随/未涉及的变量不产生无意义预览项
                if (varId !in changedVarNames && !hasOverride) return@forEach

                var effect: VarImpactEffectEnum? = null
                var reason = ""
                var notifyRequired = false
                var transitionAction = OverrideTransitionAction.KEEP
                var nextState = VarOverrideStateEnum.FOLLOW

                when {
                    varId in pendingConfirmVarNames -> {
                        effect = VarImpactEffectEnum.PENDING_CONFIRM
                        reason = "远程选项或代码库信息暂时不可用，无法确认本次发布对该覆盖值的影响（不计入失效）"
                        nextState = VarOverrideStateEnum.OVERRIDE
                    }
                    newProp == null -> {
                        if (hasOverride) {
                            effect = VarImpactEffectEnum.VAR_REMOVED
                            reason = "该变量已从变量组删除，原单独设置值不再生效（同名重建也不会沿用）"
                            nextState = VarOverrideStateEnum.STALE_REVISION
                        }
                    }
                    !PublicVarOverrideUtils.isInputVariable(newProp) -> {
                        if (hasOverride) {
                            effect = VarImpactEffectEnum.USE_GROUP_VALUE
                            reason = "变量由入参转为常量/非入参，使用变量组定义的值，原单独设置值不再生效"
                            notifyRequired = true
                            transitionAction = OverrideTransitionAction.MARK_CLEARED_NO_REVIVE
                            nextState = VarOverrideStateEnum.NOT_INPUT
                        }
                    }
                    hasOverride -> {
                        val value = values[varId]
                        val wasValidBefore = oldProp != null &&
                            PublicVarOverrideUtils.isInputVariable(oldProp) &&
                            PublicVarOverrideUtils.isValueValidWithRequired(oldProp, value)
                        val validAfter = PublicVarOverrideUtils.isValueValidWithRequired(newProp, value)
                        if (validAfter) {
                            effect = VarImpactEffectEnum.KEEP_ORIGINAL
                            reason = if (wasValidBefore) "单独设置的值仍符合新定义，保留原默认值"
                            else "取值约束放宽，原单独设置的值恢复可用"
                            nextState = VarOverrideStateEnum.OVERRIDE
                        } else {
                            effect = VarImpactEffectEnum.DEFAULT_INVALID
                            reason = "单独设置的值不符合新定义（类型/选项/约束变更），保留原配置并标记失效"
                            // 仅“原本有效本次因发布失效”触发通知；持续失效不通知
                            notifyRequired = wasValidBefore
                            nextState = VarOverrideStateEnum.INVALID
                        }
                    }
                    else -> {
                        if (oldProp?.defaultValue != newProp.defaultValue) {
                            effect = VarImpactEffectEnum.USE_NEW_DEFAULT
                            reason = "跟随变量组，默认值随变量组发布更新"
                            nextState = VarOverrideStateEnum.FOLLOW
                        }
                    }
                }

                if (effect != null) {
                    impacts.add(
                        VarGroupPublishImpactItem(
                            resourceId = snap.resourceId,
                            resourceName = snap.resourceName,
                            resourceType = snap.resourceType,
                            versionLabel = snap.versionLabel,
                            owner = snap.owner,
                            varName = varId,
                            effect = effect,
                            reason = reason,
                            notifyRequired = notifyRequired
                        )
                    )
                    if (transitionAction == OverrideTransitionAction.MARK_CLEARED_NO_REVIVE ||
                        effect == VarImpactEffectEnum.DEFAULT_INVALID ||
                        effect == VarImpactEffectEnum.KEEP_ORIGINAL
                    ) {
                        transitions.add(
                            ResourceOverrideTransition(
                                resourceKey = snap.resourceKey,
                                varName = varId,
                                action = transitionAction,
                                nextState = nextState
                            )
                        )
                    }
                }
            }
        }

        val invalidPipelineIds = impacts
            .filter { it.effect == VarImpactEffectEnum.DEFAULT_INVALID && it.resourceType == RESOURCE_TYPE_PIPELINE }
            .map { it.resourceId }.toSet()
        val invalidTemplateVersionKeys = impacts
            .filter { it.effect == VarImpactEffectEnum.DEFAULT_INVALID && it.resourceType == RESOURCE_TYPE_TEMPLATE }
            .map { "${it.resourceId}:${it.versionLabel}" }.toSet()
        val notifyOwners = impacts.filter { it.notifyRequired }.map { it.owner }.distinct()

        val summary = VarGroupPublishImpactSummary(
            invalidPipelineCount = invalidPipelineIds.size,
            invalidTemplateVersionCount = invalidTemplateVersionKeys.size,
            pendingConfirmCount = impacts.count { it.effect == VarImpactEffectEnum.PENDING_CONFIRM },
            useNewDefaultCount = impacts.count { it.effect == VarImpactEffectEnum.USE_NEW_DEFAULT },
            keepOriginalCount = impacts.count { it.effect == VarImpactEffectEnum.KEEP_ORIGINAL },
            useGroupValueCount = impacts.count { it.effect == VarImpactEffectEnum.USE_GROUP_VALUE },
            willNotifyOwners = notifyOwners.isNotEmpty(),
            notifyRecipientCount = notifyOwners.size
        )
        return VarGroupPublishImpactResult(
            groupName = groupName,
            changes = changes,
            impacts = impacts,
            summary = summary,
            transitions = transitions
        )
    }
}
