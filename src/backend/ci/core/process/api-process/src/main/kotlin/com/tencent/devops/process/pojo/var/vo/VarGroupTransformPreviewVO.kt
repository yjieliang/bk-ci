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

package com.tencent.devops.process.pojo.`var`.vo

import io.swagger.v3.oas.annotations.media.Schema

@Schema(title = "变量组模型转换预览")
data class VarGroupTransformPreviewVO(
    @get:Schema(title = "保留为自有变量的变量名（新组没有但编排仍引用）")
    val ownVarNames: List<String> = emptyList(),
    @get:Schema(title = "丢弃的变量名（未被编排引用）")
    val droppedVarNames: List<String> = emptyList(),
    @get:Schema(title = "目标组新增的变量名")
    val addedVarNames: List<String> = emptyList(),
    @get:Schema(title = "已单独保存且保留原值的变量名")
    val keptOverrideVarNames: List<String> = emptyList(),
    @get:Schema(title = "因类型不同/不再是入参而重置为目标组默认值并视为未单独保存的变量名")
    val resetVarNames: List<String> = emptyList(),
    @get:Schema(title = "模板是否存在约束实例（仅模板移除变量组时计算）")
    val hasConstraintInstance: Boolean = false,
    @get:Schema(title = "约束实例是否存在升级后不再保留的单独保存默认值（仅模板移除变量组时计算）")
    val hasInstanceSavedDefault: Boolean = false
)
