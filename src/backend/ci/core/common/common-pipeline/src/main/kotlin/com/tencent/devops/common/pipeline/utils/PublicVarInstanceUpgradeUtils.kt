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
import com.tencent.devops.common.pipeline.pojo.TemplateVariable
import com.tencent.devops.common.pipeline.pojo.`var`.InstanceUpgradePlan
import com.tencent.devops.common.pipeline.pojo.`var`.InstanceUpgradeVarDecision

/**
 * 约束实例升级纯规划（REQ-PL-042 M7）：
 * - 组变更说明：新增、不再使用及按位置配对识别的“更换”变量组说明；
 * - 实例单独设置的值逐项按目标模板变量定义判断兼容性，兼容保留，不兼容恢复跟随模板；
 * - 模板与实例各自判断各自的覆盖值兼容性（调用方传入目标模板有效默认值 newTemplateParams 即可体现模板侧判断结果）。
 */
object PublicVarInstanceUpgradeUtils {

    const val ACTION_KEEP_INSTANCE = InstanceUpgradeVarDecision.ACTION_KEEP_INSTANCE
    const val ACTION_FOLLOW_TEMPLATE = InstanceUpgradeVarDecision.ACTION_FOLLOW_TEMPLATE
    const val ACTION_REMOVE_VAR = InstanceUpgradeVarDecision.ACTION_REMOVE_VAR

    fun planUpgrade(
        oldGroupNames: List<String>,
        newGroupNames: List<String>,
        oldTemplateParams: List<BuildFormProperty>,
        newTemplateParams: List<BuildFormProperty>,
        instanceTemplateVariables: List<TemplateVariable>?
    ): InstanceUpgradePlan {
        val addedGroups = newGroupNames.filter { it !in oldGroupNames }
        val removedGroups = oldGroupNames.filter { it !in newGroupNames }
        val replacedPairs = mutableListOf<String>()
        val oldUnique = removedGroups.toMutableList()
        val newUnique = addedGroups.toMutableList()
        // 同一位置直接替换的组视为“更换”配对提示，剩余部分归为纯新增/不再使用
        val maxPair = minOf(oldUnique.size, newUnique.size)
        val replacedNotes = mutableListOf<String>()
        val pureAdded = mutableListOf<String>()
        val pureRemoved = mutableListOf<String>()
        val pairedOld = mutableSetOf<String>()
        val pairedNew = mutableSetOf<String>()
        for (i in 0 until maxPair) {
            replacedPairs.add("${oldUnique[i]} -> ${newUnique[i]}")
            replacedNotes.add("变量组更换：${oldUnique[i]} 更换为 ${newUnique[i]}")
            pairedOld.add(oldUnique[i])
            pairedNew.add(newUnique[i])
        }
        removedGroups.filter { it !in pairedOld }.forEach { pureRemoved.add(it) }
        addedGroups.filter { it !in pairedNew }.forEach { pureAdded.add(it) }

        val notes = mutableListOf<String>()
        replacedNotes.forEach { notes.add(it) }
        if (pureAdded.isNotEmpty()) notes.add("新增引用变量组：${pureAdded.joinToString("、")}")
        if (pureRemoved.isNotEmpty()) notes.add("不再使用的变量组：${pureRemoved.joinToString("、")}")
        if (notes.isEmpty()) notes.add("本次升级变量组引用无新增/移除/更换（仅组内变量或模板默认值可能变化）")

        val oldParamsById = oldTemplateParams.associateBy { it.id }
        val newParamsById = newTemplateParams.associateBy { it.id }
        val instanceVarsByKey = instanceTemplateVariables.orEmpty().associateBy { it.key }

        val allKeys = (newParamsById.keys + instanceVarsByKey.keys).toList().distinct()
        val decisions = allKeys.map { key ->
            val newParam = newParamsById[key]
            val instVar = instanceVarsByKey[key]
            val oldParam = oldParamsById[key]
            when {
                newParam == null -> InstanceUpgradeVarDecision(
                    varName = key,
                    action = ACTION_REMOVE_VAR,
                    instanceValue = instVar?.value,
                    effectiveValue = null,
                    reason = "变量已被目标模板版本移除"
                )
                !PublicVarOverrideUtils.isInputVariable(newParam) -> InstanceUpgradeVarDecision(
                    varName = key,
                    action = ACTION_FOLLOW_TEMPLATE,
                    instanceValue = instVar?.value,
                    effectiveValue = newParam.defaultValue,
                    reason = "变量在目标模板中已转为常量/非入参，使用模板定义的值"
                )
                instVar == null || instVar.value == null -> InstanceUpgradeVarDecision(
                    varName = key,
                    action = ACTION_FOLLOW_TEMPLATE,
                    instanceValue = null,
                    effectiveValue = newParam.defaultValue,
                    reason = "实例跟随模板，使用目标模板版本的有效默认值"
                )
                else -> {
                    val instValue = instVar.value
                    val sourceNote = when {
                        oldParam == null -> "模板原参数未展开/新增变量；"
                        oldParam.varGroupName != newParam.varGroupName -> "变量来源变化（${oldParam.varGroupName ?: "本地"} -> ${newParam.varGroupName ?: "本地"}）；"
                        else -> ""
                    }
                    if (PublicVarOverrideUtils.isValueValidWithRequired(newParam, instValue)) {
                        InstanceUpgradeVarDecision(
                            varName = key,
                            action = ACTION_KEEP_INSTANCE,
                            instanceValue = instValue,
                            effectiveValue = instValue?.let { PublicVarOverrideUtils.convertValue(newParam, it) } ?: newParam.defaultValue,
                            reason = "${sourceNote}实例单独设置的值符合目标定义，保留"
                        )
                    } else {
                        InstanceUpgradeVarDecision(
                            varName = key,
                            action = ACTION_FOLLOW_TEMPLATE,
                            instanceValue = instValue,
                            effectiveValue = newParam.defaultValue,
                            reason = "${sourceNote}实例单独设置的值不符合目标模板定义，恢复跟随模板"
                        )
                    }
                }
            }
        }
        return InstanceUpgradePlan(
            addedGroupNames = pureAdded,
            removedGroupNames = pureRemoved,
            replacedGroups = replacedPairs,
            groupChangeNotes = notes,
            decisions = decisions
        )
    }
}
