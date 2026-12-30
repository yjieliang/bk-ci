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

import com.fasterxml.jackson.core.type.TypeReference
import com.tencent.devops.common.api.util.JsonUtil
import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.enums.BuildFormPropertyType
import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.PublicVarGroupRef
import com.tencent.devops.common.pipeline.pojo.`var`.VarOverrideStateEnum
import com.tencent.devops.common.pipeline.pojo.`var`.VarOverrideStateResult
import com.tencent.devops.common.pipeline.pojo.`var`.YamlOverrideReconcileResult
import com.tencent.devops.common.pipeline.pojo.`var`.YamlWritebackValuesResult

/**
 * 公共变量组入参默认值覆盖（单独保存）相关工具。
 *
 * 口径（需求 #13890）：
 * - 入参 = `constant != true && required == true`（与流水线变量“是否为入参”一致，不叠加 asInstanceInput）；
 * - 是否单独保存看 `PublicVarGroupRef.overrideValues` 里有没有该变量名，有键即已单独保存，与取值无关；
 * - 只允许修改入参的默认值，常量与其它变量不可修改。
 */
object PublicVarOverrideUtils {

    /**
     * 是否为变量组入参（可单独保存默认值的变量）。
     */
    fun isInputVariable(prop: BuildFormProperty): Boolean {
        return prop.constant != true && prop.required
    }

    /**
     * 将引用中单独保存的默认值应用到变量属性上。
     * 仅对非空覆盖、且目标变量是入参时生效；覆盖值为 null 时忽略。
     */
    fun applyOverride(prop: BuildFormProperty, values: Map<String, Any?>?) {
        if (values.isNullOrEmpty() || !isInputVariable(prop)) {
            return
        }
        if (!values.containsKey(prop.id)) {
            return
        }
        applyOverrideValue(prop = prop, value = values[prop.id])
    }

    /**
     * 将单个覆盖值应用到变量属性上（入参、值非 null 且类型兼容时生效，按变量类型转换）。
     * @return 是否实际应用了覆盖
     */
    fun applyOverrideValue(prop: BuildFormProperty, value: Any?): Boolean {
        if (value == null || !isInputVariable(prop) || !isValidOverrideValue(prop, value)) {
            return false
        }
        prop.defaultValue = convertValue(prop = prop, value = value)
        return true
    }

    /**
     * 旧 YAML 缺少 `overrideValues` 字段时，保留旧 Model 中该变量组已经单独保存的入参默认值。
     *
     * 仅在目标组未在 YAML 中显式声明 `overrideValues` 字段时合并；YAML 显式写了 `overrideValues`
     * （包括空对象、删掉部分变量名）则以 YAML 为准，不合并旧值。
     *
     * @return 实际发生合并的变量组名称集合，便于调用方对合并进来的旧值做失效裁剪
     */
    fun mergeOldValues(
        newModel: Model,
        oldPublicVarGroups: List<PublicVarGroupRef>?,
        explicitValueGroupNames: Set<String>,
        previousExplicitValueGroupNames: Set<String> = emptySet()
    ): Set<String> {
        val newGroups = newModel.publicVarGroups ?: return emptySet()
        if (newGroups.isEmpty() || oldPublicVarGroups.isNullOrEmpty()) return emptySet()
        val oldValuesMap = oldPublicVarGroups
            .filter { !it.overrideValues.isNullOrEmpty() }
            .associateBy { it.groupName }
        val mergedGroups = mutableSetOf<String>()
        newGroups.forEach { newRef ->
            if (newRef.groupName in explicitValueGroupNames) return@forEach
            // 上一次 YAML 已显式写过该组 overrideValues，本次移除字段视为用户主动清空，不回填旧值
            if (newRef.groupName in previousExplicitValueGroupNames) return@forEach
            if (!newRef.overrideValues.isNullOrEmpty()) return@forEach
            val oldValues = oldValuesMap[newRef.groupName]?.overrideValues ?: return@forEach
            newRef.overrideValues = oldValues.toMap()
            mergedGroups.add(newRef.groupName)
        }
        return mergedGroups
    }

    /**
     * 轻量从原始 Model JSON 中只提取 publicVarGroups，避免旧 YAML 兼容场景全量反序列化和变量组展开。
     */
    fun extractPublicVarGroupsFromModelJson(modelJson: String): List<PublicVarGroupRef>? {
        if (modelJson.isBlank()) return null
        return try {
            val mapper = JsonUtil.getObjectMapper(formatted = false)
            val root = mapper.readTree(modelJson)
            val groupsNode = root?.get("publicVarGroups")
            if (groupsNode == null || groupsNode.isNull) return null
            mapper.convertValue(
                groupsNode,
                object : TypeReference<List<PublicVarGroupRef>>() {}
            )
        } catch (ignored: Throwable) {
            null
        }
    }

    /**
     * 按变量类型转换覆盖值（YAML 中布尔/多选可能以字符串/列表形态出现）。
     */
    fun convertValue(prop: BuildFormProperty, value: Any): Any {
        return when (prop.type) {
            BuildFormPropertyType.BOOLEAN -> when (value) {
                is String -> when (value.trim().lowercase()) {
                    "true" -> true
                    "false" -> false
                    else -> value
                }
                else -> value
            }
            BuildFormPropertyType.MULTIPLE -> when (value) {
                is List<*> -> value.joinToString(",")
                is Array<*> -> value.joinToString(",")
                else -> value
            }
            BuildFormPropertyType.STRING,
            BuildFormPropertyType.TEXTAREA,
            BuildFormPropertyType.PASSWORD -> if (value is String) value else value.toString()
            else -> value
        }
    }

    /**
     * 校验覆盖值与变量类型/选项是否兼容，避免布尔/多选/字符串等类型被静默转换成错误值。
     */
    fun isValidOverrideValue(prop: BuildFormProperty, value: Any?): Boolean {
        if (value == null) return false
        val allowedOptions = prop.options
            ?.flatMap { listOf(it.key, it.value) }
            ?.toSet()
            .orEmpty()
        return when (prop.type) {
            BuildFormPropertyType.BOOLEAN -> when (value) {
                is Boolean -> true
                is String -> value.trim().lowercase() == "true" || value.trim().lowercase() == "false"
                else -> false
            }
            BuildFormPropertyType.MULTIPLE -> {
                val items = when (value) {
                    is Collection<*> -> value.toList()
                    is Array<*> -> value.toList()
                    is String -> value.split(",")
                    else -> return false
                }
                items.all { item ->
                    val scalar = item is String || item is Number || item is Boolean
                    val text = item?.toString()?.trim()
                    scalar && (allowedOptions.isEmpty() || text in allowedOptions)
                }
            }
            BuildFormPropertyType.ENUM -> {
                if (value is Collection<*> || value is Map<*, *> || value is Array<*>) {
                    false
                } else {
                    val text = value.toString().trim()
                    allowedOptions.isEmpty() || text in allowedOptions
                }
            }
            else -> value !is Collection<*> && value !is Map<*, *> && value !is Array<*>
        }
    }

    /** 敏感值查看态统一掩码；真实值仍写入实际同步 YAML，掩码本身不参与写回 */
    const val SENSITIVE_MASK = "******"

    /**
     * 覆盖值完整有效性校验：类型/选项兼容，且当 valueNotEmpty == true 时不能为空串/空集合。
     * 允许为空时 ""、false、0 均视为有效独立取值。
     */
    fun isValueValidWithRequired(prop: BuildFormProperty, value: Any?): Boolean {
        if (!isValidOverrideValue(prop, value)) return false
        if (prop.valueNotEmpty == true) {
            when (value) {
                is String -> if (value.isEmpty()) return false
                is Collection<*> -> if (value.isEmpty()) return false
                is Array<*> -> if (value.isEmpty()) return false
            }
        }
        return true
    }

    private fun isEmptyString(value: Any?): Boolean = value is String && value.isEmpty()

    /**
     * 覆盖项状态计算（M2/M8）。是否单独设置由 hasOverride 决定，不因取值恰好等于组默认而视为跟随。
     */
    @Suppress("LongParameterList")
    fun computeOverrideState(
        prop: BuildFormProperty,
        hasOverride: Boolean,
        overrideValue: Any?,
        originRevision: Int? = null,
        currentRevision: Int? = null,
        nonInputCleared: Boolean = false
    ): VarOverrideStateResult {
        val groupDefault = prop.defaultValue
        if (!hasOverride || nonInputCleared) {
            val reason = if (nonInputCleared) "入参转非入参已清除原值，恢复跟随不还原此前单独设置值" else null
            return VarOverrideStateResult(
                state = VarOverrideStateEnum.FOLLOW,
                effectiveValue = groupDefault,
                groupDefaultValue = groupDefault,
                savedValue = null,
                followGroup = true,
                emptyValue = isEmptyString(groupDefault),
                reason = reason
            )
        }
        if (!isInputVariable(prop)) {
            return VarOverrideStateResult(
                state = VarOverrideStateEnum.NOT_INPUT,
                effectiveValue = groupDefault,
                groupDefaultValue = groupDefault,
                savedValue = overrideValue,
                followGroup = false,
                reason = "变量已转为常量/非入参，原单独设置值不再生效，使用变量组定义的值"
            )
        }
        if (originRevision != null && currentRevision != null && originRevision != currentRevision) {
            return VarOverrideStateResult(
                state = VarOverrideStateEnum.STALE_REVISION,
                effectiveValue = groupDefault,
                groupDefaultValue = groupDefault,
                savedValue = overrideValue,
                followGroup = false,
                reason = "变量已删除或同名重建，不沿用旧单独设置值"
            )
        }
        if (!isValueValidWithRequired(prop, overrideValue)) {
            return VarOverrideStateResult(
                state = VarOverrideStateEnum.INVALID,
                effectiveValue = groupDefault,
                groupDefaultValue = groupDefault,
                savedValue = overrideValue,
                followGroup = false,
                emptyValue = isEmptyString(overrideValue),
                reason = "单独设置的值不符合变量组当前类型/选项约束，已标记失效并保留原配置，放宽后可恢复"
            )
        }
        return VarOverrideStateResult(
            state = VarOverrideStateEnum.OVERRIDE,
            effectiveValue = overrideValue?.let { convertValue(prop, it) } ?: groupDefault,
            groupDefaultValue = groupDefault,
            savedValue = overrideValue,
            followGroup = false,
            emptyValue = isEmptyString(overrideValue)
        )
    }

    fun maskSensitiveValue(sensitive: Boolean?, value: Any?): Any? {
        return if (sensitive == true && value != null) SENSITIVE_MASK else value
    }

    fun isSensitiveMask(value: Any?): Boolean = value == SENSITIVE_MASK

    /**
     * M13：变更前后任一侧为敏感值时双侧脱敏（非空侧替换为掩码）。
     */
    fun pairMaskedValues(
        oldSensitive: Boolean?,
        oldValue: Any?,
        newSensitive: Boolean?,
        newValue: Any?
    ): Pair<Any?, Any?> {
        val eitherSensitive = oldSensitive == true || newSensitive == true
        if (!eitherSensitive) return oldValue to newValue
        return (if (oldValue != null) SENSITIVE_MASK else null) to
            (if (newValue != null) SENSITIVE_MASK else null)
    }

    fun isSensitiveDowngrade(oldSensitive: Boolean?, newSensitive: Boolean?): Boolean =
        oldSensitive == true && newSensitive != true

    /**
     * YAML 导入覆盖项协调（M12）：
     * - 显式 overrideValues 中已存在且值未变的项：存量重复同步保留（即使当前因上游定义变化失效），记入 keptExistingInvalidVarNames；
     * - 显式 overrideValues 中新增或修改后的值不合法：记入 invalidNewEntries 且 valid=false（上层应整体失败不落地，保留上次生效配置）；
     * - 掩码 ****** 不参与写回，保留已有真实值；值传 null 表示移除该单独设置恢复跟随；
     * - 未显式写 overrideValues（传 null）时：接受 mergeBackfillValues 中合法有效的回填值，非法/非入参自动裁剪不报错。
     */
    fun reconcileYamlGroupValues(
        propByName: Map<String, BuildFormProperty>,
        explicitValues: Map<String, Any?>?,
        existingValues: Map<String, Any?>,
        mergeBackfillValues: Map<String, Any?>? = null
    ): YamlOverrideReconcileResult {
        if (explicitValues == null) {
            val accepted = mutableMapOf<String, Any?>()
            mergeBackfillValues.orEmpty().forEach { (k, v) ->
                val prop = propByName[k] ?: return@forEach
                if (isInputVariable(prop) && isValueValidWithRequired(prop, v)) accepted[k] = v
            }
            return YamlOverrideReconcileResult(valid = true, acceptedOverrides = accepted)
        }

        val accepted = mutableMapOf<String, Any?>()
        val keptInvalid = linkedSetOf<String>()
        val invalidEntries = mutableListOf<String>()
        val skippedMask = mutableListOf<String>()
        explicitValues.forEach { (k, v) ->
            val prop = propByName[k]
            when {
                v == null -> Unit
                isSensitiveMask(v) -> {
                    if (existingValues.containsKey(k)) accepted[k] = existingValues[k]
                    skippedMask.add(k)
                }
                existingValues.containsKey(k) && existingValues[k] == v -> {
                    accepted[k] = v
                    if (prop == null || !isInputVariable(prop) || !isValueValidWithRequired(prop, v)) {
                        keptInvalid.add(k)
                    }
                }
                prop == null -> invalidEntries.add("$k：变量在目标变量组中不存在")
                !isInputVariable(prop) -> invalidEntries.add("$k：非入参不支持单独设置默认值")
                !isValueValidWithRequired(prop, v) -> invalidEntries.add("$k：值不符合变量当前类型/选项约束")
                else -> accepted[k] = v
            }
        }
        return YamlOverrideReconcileResult(
            valid = invalidEntries.isEmpty(),
            acceptedOverrides = accepted,
            keptExistingInvalidVarNames = keptInvalid,
            invalidNewEntries = invalidEntries,
            skippedMaskVarNames = skippedMask
        )
    }

    /**
     * YAML 写回 overrideValues 计算（M12）：
     * - 默认清理已不再生效项：已删除变量、当前非入参、nonInputCleared 已恢复跟随项、null 值；
     * - 因上游约束变化暂时失效（INVALID）的原配置默认保留写回，以支持“重复同步保留原配置”与“放宽恢复”；
     *   若上层确认按更激进策略清理，可传 cleanInvalidConstraintValues = true。
     * - ""、false、0 均原样保留写出。
     */
    fun valuesForYamlWriteback(
        propByName: Map<String, BuildFormProperty>,
        overrides: Map<String, Any?>,
        nonInputClearedVarNames: Set<String> = emptySet(),
        cleanInvalidConstraintValues: Boolean = false
    ): YamlWritebackValuesResult {
        val out = linkedMapOf<String, Any?>()
        val cleaned = mutableListOf<String>()
        overrides.forEach { (k, v) ->
            val prop = propByName[k]
            val shouldClean = v == null ||
                k in nonInputClearedVarNames ||
                prop == null ||
                !isInputVariable(prop) ||
                (cleanInvalidConstraintValues && !isValueValidWithRequired(prop, v))
            if (shouldClean) cleaned.add(k) else out[k] = v
        }
        return YamlWritebackValuesResult(values = out, cleanedVarNames = cleaned)
    }
}
