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

import com.tencent.devops.common.pipeline.pojo.`var`.StartupCheckResult
import com.tencent.devops.common.pipeline.pojo.`var`.StartupVarCheckIssue
import com.tencent.devops.common.pipeline.pojo.`var`.StartupVarCheckItem

/**
 * 默认值失效后的手动/自动启动校验纯规则（REQ-PL-042 M11）。
 * 仅对单独设置默认值已失效的变量应用特殊启动决策表；返回本次生效参数副本，不回写 Model 默认配置。
 */
object PublicVarStartupCheckUtils {

    const val TRIGGER_MANUAL = "MANUAL"
    const val TRIGGER_AUTO = "AUTO"

    fun checkStartupItems(
        items: List<StartupVarCheckItem>,
        inputParams: Map<String, Any?>,
        triggerType: String
    ): StartupCheckResult {
        val notes = mutableListOf<String>()
        val errors = mutableListOf<StartupVarCheckIssue>()
        val effectiveInputs = mutableMapOf<String, Any?>()
        val useEmpty = mutableListOf<String>()

        items.forEach { item ->
            val prop = item.prop
            // 启动可传入变量为非 const（包含必填入参与非必填入参）；常量不支持启动传入
            if (prop.constant == true) return@forEach
            val id = prop.id
            val hasExplicit = inputParams.containsKey(id)

            val explicitVal = inputParams[id]
            if (!item.overrideInvalid) {
                if (hasExplicit && explicitVal != null) {
                    effectiveInputs[id] = PublicVarOverrideUtils.convertValue(prop, explicitVal)
                }
                return@forEach
            }

            val reasonText = item.invalidReason ?: "单独设置的默认值不符合当前变量组定义"
            val handlingText = when {
                hasExplicit -> "本次已显式传入参数，将按传入值校验执行"
                triggerType == TRIGGER_MANUAL && prop.required -> "手动执行必填入参需提供有效值，本次不自动选用替代值"
                triggerType == TRIGGER_MANUAL && !prop.required -> "手动执行非必填入参留空，本次将使用空值执行"
                else -> "自动触发未传入对应参数，无论是否必填均阻止启动"
            }
            notes.add("入参 $id 默认值失效原因：$reasonText；本次处理方式：$handlingText")

            when {
                hasExplicit -> {
                    val inputVal = explicitVal
                    if (inputVal != null && PublicVarOverrideUtils.isValueValidWithRequired(prop, inputVal)) {
                        effectiveInputs[id] = PublicVarOverrideUtils.convertValue(prop, inputVal)
                    } else {
                        errors.add(
                            StartupVarCheckIssue(
                                varName = id,
                                code = "STARTUP_EXPLICIT_VALUE_INVALID",
                                reason = "入参 $id 显式传入的值无效（显式传入无效值不回退到默认值）",
                                suggestion = "请修改为符合变量类型/选项要求的有效值后重新执行"
                            )
                        )
                    }
                }
                triggerType == TRIGGER_MANUAL -> {
                    if (prop.required) {
                        errors.add(
                            StartupVarCheckIssue(
                                varName = id,
                                code = "STARTUP_REQUIRED_VALUE_MISSING",
                                reason = "默认值失效且手动执行必填入参未提供有效值：$reasonText",
                                suggestion = "请在执行预览中手动填写有效参数值，或前往编辑页修正默认值/恢复跟随"
                            )
                        )
                    } else {
                        effectiveInputs[id] = ""
                        useEmpty.add(id)
                    }
                }
                triggerType == TRIGGER_AUTO -> {
                    errors.add(
                        StartupVarCheckIssue(
                            varName = id,
                            code = "STARTUP_AUTO_PARAM_MISSING",
                            reason = "默认值失效且自动触发未传入对应参数（无论是否必填均阻止启动）：$reasonText",
                            suggestion = "请在触发器/WebHook 参数中显式传入有效值，或由维护人修正变量默认值/恢复跟随"
                        )
                    )
                }
            }
        }
        return StartupCheckResult(
            allowed = errors.isEmpty(),
            previewNotes = notes,
            errors = errors,
            effectiveInputs = effectiveInputs,
            useEmptyValueVarNames = useEmpty
        )
    }
}
