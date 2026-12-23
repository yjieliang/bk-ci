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

/**
 * 公共变量组入参默认值覆盖（单独保存）相关工具。
 *
 * 口径（需求 #13890）：
 * - 入参 = `constant != true && required == true`（与流水线变量“是否为入参”一致，不叠加 asInstanceInput）；
 * - 是否单独保存看 `PublicVarGroupRef.values` 里有没有该变量名，有键即已单独保存，与取值无关；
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
     * 旧 YAML 缺少 `values` 字段时，保留旧 Model 中该变量组已经单独保存的入参默认值。
     *
     * 仅在目标组未在 YAML 中显式声明 `values` 字段时合并；YAML 显式写了 `values`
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
            .filter { !it.values.isNullOrEmpty() }
            .associateBy { it.groupName }
        val mergedGroups = mutableSetOf<String>()
        newGroups.forEach { newRef ->
            if (newRef.groupName in explicitValueGroupNames) return@forEach
            // 上一次 YAML 已显式写过该组 values，本次移除字段视为用户主动清空，不回填旧值
            if (newRef.groupName in previousExplicitValueGroupNames) return@forEach
            if (!newRef.values.isNullOrEmpty()) return@forEach
            val oldValues = oldValuesMap[newRef.groupName]?.values ?: return@forEach
            newRef.values = oldValues.toMap()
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
}
